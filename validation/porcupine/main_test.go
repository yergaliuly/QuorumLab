package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestCLIWritesIndependentReportAndVisualization(t *testing.T) {
	directory := t.TempDir()
	input := filepath.Join(directory, "history.json")
	report := filepath.Join(directory, "report.json")
	html := filepath.Join(directory, "history.html")
	raw := []byte(encodedHistory(t))
	if err := os.WriteFile(input, raw, 0600); err != nil {
		t.Fatal(err)
	}
	var stdout, stderr bytes.Buffer
	if code := run([]string{"--history", input, "--report", report, "--html", html, "--timeout-ms", "1000"}, &stdout, &stderr); code != 0 {
		t.Fatalf("exit %d %s", code, stderr.String())
	}
	var result Report
	data, err := os.ReadFile(report)
	if err != nil {
		t.Fatal(err)
	}
	if err = json.Unmarshal(data, &result); err != nil {
		t.Fatal(err)
	}
	hash := sha256.Sum256(raw)
	if result.Verdict != "Ok" || result.HistorySHA256 != hex.EncodeToString(hash[:]) || result.UnknownOperations != 1 {
		t.Fatalf("%+v", result)
	}
	info, err := os.Stat(html)
	if err != nil || info.Size() < 1000 {
		t.Fatalf("missing visualization: %v", err)
	}
}
func TestCLIRefusesExistingOutputBeforeWritingOtherArtifact(t *testing.T) {
	directory := t.TempDir()
	input := filepath.Join(directory, "history.json")
	report := filepath.Join(directory, "report.json")
	html := filepath.Join(directory, "history.html")
	_ = os.WriteFile(input, []byte(encodedHistory(t)), 0600)
	_ = os.WriteFile(report, []byte("keep"), 0600)
	var output bytes.Buffer
	if code := run([]string{"--history", input, "--report", report, "--html", html, "--timeout-ms", "1000"}, &output, &output); code != 2 {
		t.Fatalf("exit %d", code)
	}
	data, _ := os.ReadFile(report)
	if string(data) != "keep" {
		t.Fatal("existing artifact overwritten")
	}
	if _, err := os.Stat(html); !os.IsNotExist(err) {
		t.Fatal("partial output created before checking paths")
	}
}
func TestIllegalHistoryProducesNonzeroVerdictAndArtifacts(t *testing.T) {
	directory := t.TempDir()
	input := filepath.Join(directory, "history.json")
	report := filepath.Join(directory, "report.json")
	html := filepath.Join(directory, "history.html")
	raw := strings.Replace(encodedHistory(t), `"revision":7,"valueBase64":"AQ=="`, `"revision":7,"valueBase64":"Ag=="`, 1)
	_ = os.WriteFile(input, []byte(raw), 0600)
	var output bytes.Buffer
	if code := run([]string{"--history", input, "--report", report, "--html", html, "--timeout-ms", "1000"}, &output, &output); code != 1 {
		t.Fatalf("exit %d %s", code, output.String())
	}
	data, err := os.ReadFile(report)
	if err != nil || !bytes.Contains(data, []byte(`"verdict":"Illegal"`)) {
		t.Fatalf("%s %v", data, err)
	}
}
func TestInvalidCLIArgumentsCannotStartUnboundedCheck(t *testing.T) {
	var output bytes.Buffer
	for _, args := range [][]string{nil, {"--shell", "x"}, {"--history", "x", "--report", "y", "--html", "z", "--timeout-ms", "0"}} {
		if code := run(args, &output, &output); code != 2 {
			t.Fatalf("exit %d", code)
		}
	}
}
