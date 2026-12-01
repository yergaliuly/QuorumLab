package main

import (
	"context"
	"encoding/json"
	"fmt"
	"github.com/anishathalye/porcupine"
	"hash/fnv"
	"math"
	"reflect"
	"runtime"
	"sort"
	"strings"
	"time"
)

const modelVersion = "quorumlab-kv-v1"

type cell struct {
	Value    string
	Revision int64
	Deleted  bool
}
type session struct {
	Sequence int64
	Command  Command
	Response Result
}
type modelState struct {
	Cells    map[string]cell
	Sessions map[string]session
	Revision int64
	// Search obligations, not product state: remaining observed GETs at each key revision.
	Reads map[string]map[int64]int
}
type Report struct {
	Schema                 int    `json:"schema"`
	HistorySHA256          string `json:"historySha256"`
	GoVersion              string `json:"goVersion"`
	Verdict                string `json:"verdict"`
	Model                  string `json:"model"`
	Porcupine              string `json:"porcupine"`
	Operations             int    `json:"operations"`
	UnknownOperations      int    `json:"unknownOperations"`
	ElapsedNanos           int64  `json:"elapsedNanos"`
	TimeoutNanos           int64  `json:"timeoutNanos"`
	ValueRepresentation    string `json:"valueRepresentation"`
	DistinctNonemptyValues int    `json:"distinctNonemptyValues"`
	RevisionPruning        string `json:"revisionPruning"`
}
type CheckDetails struct {
	Model porcupine.Model
	Info  porcupine.LinearizationInfo
}

func checkHistory(history History, timeout time.Duration) (Report, CheckDetails, error) {
	if err := validateHistory(history); err != nil {
		return Report{}, CheckDetails{}, err
	}
	if timeout <= 0 {
		return Report{}, CheckDetails{}, fmt.Errorf("positive timeout required")
	}
	history, distinctValues := internValues(history)
	model := makeModel(history)
	operations := make([]porcupine.Operation, 0, len(history.Operations))
	var last int64
	unknown := 0
	for _, op := range history.Operations {
		if op.Call > last {
			last = op.Call
		}
		if op.Return != nil && *op.Return > last {
			last = *op.Return
		}
	}
	for i, op := range history.Operations {
		returned := last + 1
		if op.Return != nil {
			returned = *op.Return
		} else {
			unknown++
		}
		// A synthetic end AFTER all observed events leaves unknown operations open throughout the history.
		operations = append(operations, porcupine.Operation{ClientId: i, Input: op.Command, Call: op.Call, Output: op.Result, Return: returned, Metadata: op.ID})
	}
	start := time.Now()
	verdict, info := porcupine.CheckOperationsVerbose(model, operations, timeout)
	elapsed := time.Since(start)
	if elapsed > timeout {
		verdict = porcupine.Unknown
	} // A late result must not escape the outer explicit budget.
	return Report{Schema: 1, GoVersion: runtime.Version(), Verdict: string(verdict), Model: modelVersion, Porcupine: "v1.3.1", Operations: len(operations), UnknownOperations: unknown, ElapsedNanos: elapsed.Nanoseconds(), TimeoutNanos: timeout.Nanoseconds(), ValueRepresentation: "exact-interned-v1", DistinctNonemptyValues: distinctValues, RevisionPruning: "observed-mutations-and-reads-v2"}, CheckDetails{model, info}, nil
}
func makeModel(history History) porcupine.Model {
	return makeModelWithPruning(history, true)
}
func makeModelWithPruning(history History, prune bool) porcupine.Model {
	observedSet := map[int64]bool{}
	requiredSet := map[int64]bool{}
	var reads map[string]map[int64]int
	if prune {
		reads = map[string]map[int64]int{}
	}
	for _, op := range history.Operations {
		observedSet[op.Command.ExpectedRevision] = true
		if op.Result != nil {
			observedSet[op.Result.Revision] = true
			if op.Command.Operation != "GET" && op.Result.Code == "OK" {
				requiredSet[op.Result.Revision] = true
			}
			if prune && op.Command.Operation == "GET" {
				if reads[op.Command.Key] == nil {
					reads[op.Command.Key] = map[int64]int{}
				}
				reads[op.Command.Key][op.Result.Revision]++
			}
		}
	}
	observed := make([]int64, 0, len(observedSet))
	for revision := range observedSet {
		observed = append(observed, revision)
	}
	sort.Slice(observed, func(i, j int) bool { return observed[i] < observed[j] })
	required := make([]int64, 0, len(requiredSet))
	for revision := range requiredSet {
		required = append(required, revision)
	}
	sort.Slice(required, func(i, j int) bool { return required[i] < required[j] })
	nondeterministic := porcupine.NondeterministicModel{
		Init: func() []any {
			return []any{modelState{Cells: map[string]cell{}, Sessions: map[string]session{}, Reads: reads}}
		},
		StepContext: func(ctx context.Context, state, input, output any) []any {
			current := state.(modelState)
			maximum := int64(math.MaxInt64)
			if prune {
				// Every observed successful mutation R must have first applied at R, even if its
				// response is a cached retry. Once global revision passes R, a missing first apply
				// is impossible. Prune only branches that skip such a necessary revision.
				next := sort.Search(len(required), func(i int) bool { return required[i] > current.Revision })
				if next < len(required) {
					maximum = required[next]
				}
			}
			return successors(ctx, current, input.(Command), output.(*Result), history.MaxSessions, observed, maximum)
		},
		Equal: func(a, b any) bool { return reflect.DeepEqual(a, b) },
		Hash: func(value any) uint64 {
			bytes, _ := json.Marshal(value)
			hash := fnv.New64a()
			_, _ = hash.Write(bytes)
			return hash.Sum64()
		},
		DescribeOperation: func(input, output any) string {
			command := input.(Command)
			result := output.(*Result)
			if result == nil {
				return fmt.Sprintf("%s %q -> UNKNOWN", command.Operation, command.Key)
			}
			return fmt.Sprintf("%s %q -> %s rev=%d", command.Operation, command.Key, result.Code, result.Revision)
		},
	}
	// No key partition: a session and the global increasing revision span multiple keys.
	return nondeterministic.ToModel()
}
func successors(ctx context.Context, state modelState, command Command, output *Result, capacity int, observed []int64, maximum int64) []any {
	if ctx.Err() != nil {
		return nil
	}
	next := []any{}
	if output == nil {
		next = append(next, state)
	} // Unknown operation may be omitted.
	matching := func(result Result) bool { return output == nil || reflect.DeepEqual(result, *output) }
	old, present := state.Cells[command.Key]
	revision := old.Revision
	if command.Operation == "GET" {
		result := Result{Code: "KEY_NOT_FOUND", Revision: revision}
		if present && !old.Deleted {
			value := old.Value
			result = Result{Code: "OK", Revision: revision, ValueBase64: &value}
		}
		if matching(result) {
			if output != nil && state.Reads != nil {
				state = consumeRead(state, command.Key, output.Revision)
			}
			next = append(next, state)
		}
		return next
	}
	request := command.Request
	client := strings.ToLower(request.ClientID)
	previous, known := state.Sessions[client]
	var immediate *Result
	if known {
		switch {
		case request.Sequence < previous.Sequence:
			immediate = &Result{Code: "STALE_SEQUENCE"}
		case request.Sequence == previous.Sequence:
			if sameCommand(command, previous.Command) {
				cached := previous.Response
				immediate = &cached
			} else {
				immediate = &Result{Code: "REQUEST_CONFLICT"}
			}
		case request.Sequence-previous.Sequence != 1:
			immediate = &Result{Code: "OUT_OF_ORDER"}
		}
	} else if request.Sequence != 1 {
		immediate = &Result{Code: "OUT_OF_ORDER"}
	} else if len(state.Sessions) >= capacity {
		immediate = &Result{Code: "SESSION_LIMIT"}
	}
	if immediate != nil {
		if matching(*immediate) {
			next = append(next, state)
		}
		return next
	}
	var unchanged *Result
	if command.Operation == "CAS" && command.ExpectedRevision != revision {
		unchanged = &Result{Code: "CAS_MISMATCH", Revision: revision}
	}
	if command.Operation == "DELETE" && (!present || old.Deleted) {
		unchanged = &Result{Code: "KEY_NOT_FOUND", Revision: revision}
	}
	if unchanged != nil {
		if matching(*unchanged) {
			next = append(next, withSession(state, command, *unchanged, state.Cells, state.Revision))
		}
		return next
	}
	candidates := observed
	if output != nil {
		candidates = []int64{output.Revision}
	} else if state.Revision < math.MaxInt64 {
		candidates = append(append([]int64{}, observed...), state.Revision+1)
	}
	seen := map[int64]bool{}
	for _, revision := range candidates {
		if ctx.Err() != nil {
			return nil
		}
		if revision <= state.Revision || revision > maximum || seen[revision] {
			continue
		}
		// GET has no cached response. Every observed read of key at revision R must occur
		// before that key advances past R, since tombstones also retain increasing revisions.
		blocked := false
		for required, count := range state.Reads[command.Key] {
			if count > 0 && required < revision {
				blocked = true
				break
			}
		}
		if blocked {
			continue
		}
		seen[revision] = true
		result := Result{Code: "OK", Revision: revision}
		if !matching(result) {
			continue
		}
		cells := make(map[string]cell, len(state.Cells)+1)
		for key, value := range state.Cells {
			cells[key] = value
		}
		value := command.ValueBase64
		deleted := command.Operation == "DELETE"
		if deleted {
			value = ""
		}
		cells[command.Key] = cell{value, revision, deleted}
		next = append(next, withSession(state, command, result, cells, revision))
	}
	return next
}
func withSession(state modelState, command Command, response Result, cells map[string]cell, revision int64) modelState {
	sessions := make(map[string]session, len(state.Sessions)+1)
	for id, value := range state.Sessions {
		sessions[id] = value
	}
	sessions[strings.ToLower(command.Request.ClientID)] = session{command.Request.Sequence, command, response}
	return modelState{cells, sessions, revision, state.Reads}
}

func consumeRead(state modelState, key string, revision int64) modelState {
	outer := make(map[string]map[int64]int, len(state.Reads))
	for k, counts := range state.Reads {
		outer[k] = counts
	}
	inner := make(map[int64]int, len(state.Reads[key]))
	for r, count := range state.Reads[key] {
		inner[r] = count
	}
	inner[revision]--
	if inner[revision] < 0 {
		panic("Read obligation consumed twice")
	}
	if inner[revision] == 0 {
		delete(inner, revision)
	}
	if len(inner) == 0 {
		delete(outer, key)
	} else {
		outer[key] = inner
	}
	state.Reads = outer
	return state
}
