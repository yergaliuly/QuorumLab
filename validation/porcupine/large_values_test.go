package main

import (
	"bytes"
	"encoding/base64"
	"os"
	"testing"
	"time"
)

// This is the actual 263-operation schedule which exhausted 5s and then30s with64KiB values.
// Short fixture symbols are expanded into distinct full-size values before invoking the checker.
func TestLargeConcurrentValuesCompleteWithinExplicitBudget(t *testing.T) {
	data, err := os.ReadFile("testdata/large-values-schedule.json")
	if err != nil {
		t.Fatal(err)
	}
	history, err := decodeHistory(data)
	if err != nil {
		t.Fatal(err)
	}
	values := map[string]string{}
	expand := func(value string) string {
		if value == "" {
			return value
		}
		if existing, ok := values[value]; ok {
			return existing
		}
		symbol, err := base64.StdEncoding.DecodeString(value)
		if err != nil || len(symbol) != 8 {
			t.Fatalf("invalid fixture symbol %q", value)
		}
		expanded := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{symbol[7]}, 65536))
		values[value] = expanded
		return expanded
	}
	for i := range history.Operations {
		operation := &history.Operations[i]
		operation.Command.ValueBase64 = expand(operation.Command.ValueBase64)
		if operation.Result != nil && operation.Result.ValueBase64 != nil {
			value := expand(*operation.Result.ValueBase64)
			operation.Result.ValueBase64 = &value
		}
	}
	report, _, err := checkHistory(history, 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	if report.Verdict != "Ok" {
		t.Fatalf("large valid schedule did not finish: %+v", report)
	}
}
