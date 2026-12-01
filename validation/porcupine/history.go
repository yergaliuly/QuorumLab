package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"regexp"
	"strconv"
	"strings"
	"unicode/utf8"
)

const maxHistoryBytes = 64 * 1024 * 1024

type History struct {
	Schema      int         `json:"schema"`
	MaxSessions int         `json:"maxSessions"`
	Operations  []Operation `json:"operations"`
}
type Operation struct {
	ID      int64   `json:"id"`
	Call    int64   `json:"call"`
	Return  *int64  `json:"return"`
	Command Command `json:"command"`
	Result  *Result `json:"result"`
}
type Command struct {
	Operation        string   `json:"operation"`
	Key              string   `json:"key"`
	ValueBase64      string   `json:"valueBase64"`
	ExpectedRevision int64    `json:"expectedRevision"`
	Request          *Request `json:"request"`
}
type Request struct {
	ClientID string `json:"clientId"`
	Sequence int64  `json:"sequence"`
}
type Result struct {
	Code        string  `json:"code"`
	Revision    int64   `json:"revision"`
	ValueBase64 *string `json:"valueBase64"`
}

var uuidPattern = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)

func decodeHistory(data []byte) (History, error) {
	var history History
	if len(data) > maxHistoryBytes || !utf8.Valid(data) || !validJSONStrings(data) {
		return history, errors.New("invalid history size/UTF-8")
	}
	decoder := json.NewDecoder(bytes.NewReader(data))
	decoder.UseNumber()
	tree, err := readJSON(decoder, 0)
	if err != nil {
		return history, err
	}
	if _, err = decoder.Token(); err != io.EOF {
		return history, errors.New("trailing JSON")
	}
	if err = historyShape(tree); err != nil {
		return history, err
	}
	decoder = json.NewDecoder(bytes.NewReader(data))
	decoder.DisallowUnknownFields()
	if err = decoder.Decode(&history); err != nil {
		return history, err
	}
	return history, validateHistory(history)
}

// encoding/json replaces unpaired UTF-16 escapes with U+FFFD. Reject them before parsing so keys
// cannot silently change identity relative to the Java public contract.
func validJSONStrings(data []byte) bool {
	inside := false
	for i := 0; i < len(data); i++ {
		if data[i] == '"' {
			inside = !inside
			continue
		}
		if !inside || data[i] != '\\' {
			continue
		}
		i++
		if i >= len(data) {
			return false
		}
		if data[i] != 'u' {
			continue
		}
		if i+4 >= len(data) {
			return false
		}
		code, err := strconv.ParseUint(string(data[i+1:i+5]), 16, 16)
		if err != nil {
			return false
		}
		i += 4
		if code >= 0xd800 && code <= 0xdbff {
			if i+6 >= len(data) || data[i+1] != '\\' || data[i+2] != 'u' {
				return false
			}
			low, err := strconv.ParseUint(string(data[i+3:i+7]), 16, 16)
			if err != nil || low < 0xdc00 || low > 0xdfff {
				return false
			}
			i += 6
		} else if code >= 0xdc00 && code <= 0xdfff {
			return false
		}
	}
	return !inside
}

// Token parsing retains duplicate-field detection before encoding/json can overwrite a field.
func readJSON(decoder *json.Decoder, depth int) (any, error) {
	if depth > 8 {
		return nil, errors.New("JSON nesting limit")
	}
	token, err := decoder.Token()
	if err != nil {
		return nil, err
	}
	if delimiter, ok := token.(json.Delim); ok {
		if delimiter == '{' {
			object := map[string]any{}
			for decoder.More() {
				keyToken, e := decoder.Token()
				if e != nil {
					return nil, e
				}
				key, ok := keyToken.(string)
				if !ok {
					return nil, errors.New("invalid key")
				}
				if _, exists := object[key]; exists {
					return nil, fmt.Errorf("duplicate field %s", key)
				}
				value, e := readJSON(decoder, depth+1)
				if e != nil {
					return nil, e
				}
				object[key] = value
			}
			_, err = decoder.Token()
			return object, err
		}
		if delimiter == '[' {
			array := []any{}
			for decoder.More() {
				if len(array) >= 100000 {
					return nil, errors.New("array limit")
				}
				value, e := readJSON(decoder, depth+1)
				if e != nil {
					return nil, e
				}
				array = append(array, value)
			}
			_, err = decoder.Token()
			return array, err
		}
		return nil, errors.New("unexpected JSON delimiter")
	}
	return token, nil
}
func fields(value any, names ...string) (map[string]any, error) {
	object, ok := value.(map[string]any)
	if !ok || len(object) != len(names) {
		return nil, errors.New("unexpected/missing object fields")
	}
	for _, name := range names {
		if _, ok := object[name]; !ok {
			return nil, fmt.Errorf("missing %s", name)
		}
	}
	return object, nil
}
func numberFields(object map[string]any, names ...string) error {
	for _, name := range names {
		if _, ok := object[name].(json.Number); !ok {
			return fmt.Errorf("expected number %s", name)
		}
	}
	return nil
}
func historyShape(value any) error {
	root, err := fields(value, "schema", "maxSessions", "operations")
	if err != nil {
		return err
	}
	if err = numberFields(root, "schema", "maxSessions"); err != nil {
		return err
	}
	operations, ok := root["operations"].([]any)
	if !ok {
		return errors.New("expected operations array")
	}
	for _, raw := range operations {
		op, e := fields(raw, "id", "call", "return", "command", "result")
		if e != nil {
			return e
		}
		if e = numberFields(op, "id", "call"); e != nil {
			return e
		}
		if op["return"] != nil {
			if e = numberFields(op, "return"); e != nil {
				return e
			}
		}
		command, e := fields(op["command"], "operation", "key", "valueBase64", "expectedRevision", "request")
		if e != nil {
			return e
		}
		if e = numberFields(command, "expectedRevision"); e != nil {
			return e
		}
		for _, name := range []string{"operation", "key", "valueBase64"} {
			if _, ok := command[name].(string); !ok {
				return fmt.Errorf("expected command string %s", name)
			}
		}
		if command["request"] != nil {
			request, e := fields(command["request"], "clientId", "sequence")
			if e != nil {
				return e
			}
			if e = numberFields(request, "sequence"); e != nil {
				return e
			}
			if _, ok := request["clientId"].(string); !ok {
				return errors.New("expected clientId")
			}
		}
		if op["result"] != nil {
			output, e := fields(op["result"], "code", "revision", "valueBase64")
			if e != nil {
				return e
			}
			if e = numberFields(output, "revision"); e != nil {
				return e
			}
			if _, ok := output["code"].(string); !ok {
				return errors.New("expected result code")
			}
			if output["valueBase64"] != nil {
				if _, ok := output["valueBase64"].(string); !ok {
					return errors.New("expected result value")
				}
			}
		}
	}
	return nil
}
func validValue(encoded string) bool {
	value, err := base64.StdEncoding.Strict().DecodeString(encoded)
	return err == nil && len(value) <= 65536 && base64.StdEncoding.EncodeToString(value) == encoded
}
func validateHistory(history History) error {
	if history.Schema != 1 || history.MaxSessions < 1 || history.MaxSessions > 1000000 || len(history.Operations) > 100000 {
		return errors.New("unsupported schema/limits")
	}
	ids, events := map[int64]bool{}, map[int64]bool{}
	for _, op := range history.Operations {
		if op.ID < 0 || ids[op.ID] || op.Call < 0 || op.Call == math.MaxInt64 || events[op.Call] {
			return errors.New("invalid duplicate ID/event")
		}
		ids[op.ID] = true
		events[op.Call] = true
		if (op.Return == nil) != (op.Result == nil) {
			return errors.New("return/result presence mismatch")
		}
		if op.Return != nil {
			if *op.Return <= op.Call || *op.Return == math.MaxInt64 || events[*op.Return] {
				return errors.New("invalid completion interval")
			}
			events[*op.Return] = true
		}
		command := op.Command
		if len(command.Key) < 1 || len(command.Key) > 256 || !utf8.ValidString(command.Key) || !validValue(command.ValueBase64) || command.ExpectedRevision < 0 {
			return errors.New("invalid command bounds")
		}
		switch command.Operation {
		case "GET", "PUT", "DELETE", "CAS":
		default:
			return errors.New("unknown command")
		}
		if (command.Operation == "GET") != (command.Request == nil) || (command.Operation != "CAS" && command.ExpectedRevision != 0) || ((command.Operation == "GET" || command.Operation == "DELETE") && command.ValueBase64 != "") {
			return errors.New("invalid command fields")
		}
		if command.Request != nil && (command.Request.Sequence < 1 || !uuidPattern.MatchString(command.Request.ClientID)) {
			return errors.New("invalid request identity")
		}
		if op.Result != nil {
			output := op.Result
			if output.Revision < 0 {
				return errors.New("negative revision")
			}
			switch output.Code {
			case "OK", "KEY_NOT_FOUND", "CAS_MISMATCH":
			case "STALE_SEQUENCE", "OUT_OF_ORDER", "REQUEST_CONFLICT", "SESSION_LIMIT":
				if output.Revision != 0 {
					return errors.New("invalid error revision")
				}
			default:
				return errors.New("unknown result code")
			}
			if output.ValueBase64 != nil && (output.Code != "OK" || !validValue(*output.ValueBase64)) {
				return errors.New("invalid result value")
			}
		}
	}
	return nil
}
func sameCommand(a, b Command) bool {
	if a.Operation != b.Operation || a.Key != b.Key || a.ValueBase64 != b.ValueBase64 || a.ExpectedRevision != b.ExpectedRevision || (a.Request == nil) != (b.Request == nil) {
		return false
	}
	return a.Request == nil || (a.Request.Sequence == b.Request.Sequence && strings.EqualFold(a.Request.ClientID, b.Request.ClientID))
}
