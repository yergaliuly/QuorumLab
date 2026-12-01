package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"github.com/anishathalye/porcupine"
	"testing"
)

func TestInterningIsInjectiveAndPreservesEmptyNullRetryAndOriginalHistory(t *testing.T) {
	one := bytes.Repeat([]byte{17}, 65536)
	two := append([]byte(nil), one...)
	two[len(two)-1] = 18 // Same length and prefix must not make values equal.
	a, b := base64.StdEncoding.EncodeToString(one), base64.StdEncoding.EncodeToString(two)
	history := History{Schema: 1, MaxSessions: 2, Operations: []Operation{
		operation(1, 1, 2, put(clientA, 1, a), result("OK", 2, nil)),
		operation(2, 3, 4, get(), result("OK", 2, pointer(a))),
		operation(3, 5, 6, put(clientA, 1, b), result("REQUEST_CONFLICT", 0, nil)),
		operation(4, 7, 8, put(clientB, 1, ""), result("OK", 4, nil)),
		operation(5, 9, 10, get(), result("OK", 4, pointer(""))),
		operation(6, 11, 0, put(clientB, 2, b), nil),
	}}
	before, _ := json.Marshal(history)
	compact, count := internValues(history)
	after, _ := json.Marshal(history)
	if !bytes.Equal(before, after) {
		t.Fatal("interning mutated source history")
	}
	if count != 2 {
		t.Fatalf("distinct values=%d", count)
	}
	first, second := compact.Operations[0].Command.ValueBase64, compact.Operations[2].Command.ValueBase64
	if first == second || first == "" || len(first) > 20 || len(second) > 20 {
		t.Fatal("symbols must be small and distinct")
	}
	if *compact.Operations[1].Result.ValueBase64 != first {
		t.Fatal("GET result must use the exact same symbol")
	}
	if compact.Operations[3].Command.ValueBase64 != "" || compact.Operations[4].Result.ValueBase64 == nil || *compact.Operations[4].Result.ValueBase64 != "" {
		t.Fatal("empty value is distinct from missing result")
	}
	if compact.Operations[5].Result != nil || compact.Operations[5].Return != nil {
		t.Fatal("unknown interval changed")
	}
	check(t, porcupine.Ok, history.Operations...)
	incorrect := append([]Operation(nil), history.Operations...)
	incorrect[2].Result = result("OK", 2, nil)
	check(t, porcupine.Illegal, incorrect...)
}
