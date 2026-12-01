package main

import (
	"encoding/json"
	"github.com/anishathalye/porcupine"
	"strings"
	"testing"
	"time"
)

func encodedHistory(t *testing.T) string {
	t.Helper()
	data, err := json.Marshal(History{Schema: 1, MaxSessions: 2, Operations: []Operation{operation(1, 1, 0, put(clientA, 1, "AQ=="), nil), operation(2, 2, 3, get(), result("OK", 7, pointer("AQ==")))}})
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}
func TestStrictPortableHistoryRoundtrip(t *testing.T) {
	data := encodedHistory(t)
	history, err := decodeHistory([]byte(data))
	if err != nil {
		t.Fatal(err)
	}
	if history.Operations[0].Return != nil || history.Operations[0].Result != nil {
		t.Fatal("unknown acquired completion")
	}
	report, _, err := checkHistory(history, time.Second)
	if err != nil || report.Verdict != string(porcupine.Ok) {
		t.Fatalf("%+v %v", report, err)
	}
}
func TestMalformedHistoryIsNotSilentlyReinterpreted(t *testing.T) {
	original := encodedHistory(t)
	cases := []string{"{}", "null", original + " {}", strings.Replace(original, `"schema":1`, `"schema":1,"schema":1`, 1),
		strings.Replace(original, `"schema":1`, `"schema":null`, 1), strings.Replace(original, `"schema":1`, `"schema":2`, 1),
		strings.Replace(original, `"call":1`, `"call":1.5`, 1), strings.Replace(original, `"call":1`, `"call":null`, 1),
		strings.Replace(original, `"call":2`, `"call":1`, 1), strings.Replace(original, `"id":2`, `"id":1`, 1),
		strings.Replace(original, `"return":null`, `"return":4`, 1), strings.Replace(original, `"valueBase64":"AQ=="`, `"valueBase64":"AB=="`, 1),
		strings.Replace(original, `"key":"x"`, `"key":"\ud800"`, 1), strings.Replace(original, `"key":"x"`, `"key":"\udc00"`, 1),
		strings.Replace(original, `"maxSessions":2`, `"maxSessions":2,"extra":0`, 1)}
	for i, data := range cases {
		if _, err := decodeHistory([]byte(data)); err == nil {
			t.Errorf("case %d accepted: %s", i, data)
		}
	}
}
func TestBudgetExhaustionIsUnknownNeverOk(t *testing.T) {
	history, err := decodeHistory([]byte(encodedHistory(t)))
	if err != nil {
		t.Fatal(err)
	}
	report, _, err := checkHistory(history, time.Nanosecond)
	if err != nil {
		t.Fatal(err)
	}
	if report.Verdict != string(porcupine.Unknown) {
		t.Fatalf("deadline escaped: %+v", report)
	}
	if _, _, err = checkHistory(history, 0); err == nil {
		t.Fatal("zero means unbounded in library; adapter must reject it")
	}
}

func TestValidUnicodePairAndLiteralBackslashArePreserved(t *testing.T) {
	for _, pair := range [][2]string{{`"key":"\ud83d\ude00"`, "😀"}, {`"key":"\\ud800"`, `\ud800`}} {
		raw := strings.Replace(encodedHistory(t), `"key":"x"`, pair[0], 1)
		history, err := decodeHistory([]byte(raw))
		if err != nil {
			t.Fatal(err)
		}
		if history.Operations[0].Command.Key != pair[1] {
			t.Fatalf("key changed: %q", history.Operations[0].Command.Key)
		}
	}
}
