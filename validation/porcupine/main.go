package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"github.com/anishathalye/porcupine"
	"io"
	"os"
	"path/filepath"
	"time"
)

func main() { os.Exit(run(os.Args[1:], os.Stdout, os.Stderr)) }
func run(args []string, stdout, stderr io.Writer) int {
	fail := func(err error) int { fmt.Fprintln(stderr, err); return 2 }
	flags := flag.NewFlagSet("quorumlab-porcupine", flag.ContinueOnError)
	flags.SetOutput(stderr)
	input := flags.String("history", "", "versioned history JSON")
	reportPath := flags.String("report", "", "new JSON report path")
	htmlPath := flags.String("html", "", "new HTML visualization path")
	timeout := flags.Int("timeout-ms", 0, "explicit checker deadline, 1..60000ms")
	// Four explicit option/value pairs; no implicit unbounded timeout or positional inputs.
	if len(args) != 8 {
		return fail(errors.New("required: --history file --report newfile --html newfile --timeout-ms N"))
	}
	if err := flags.Parse(args); err != nil {
		return 2
	}
	if flags.NArg() != 0 || *input == "" || *reportPath == "" || *htmlPath == "" || *timeout < 1 || *timeout > 60000 {
		return fail(errors.New("invalid paths/timeout"))
	}
	reportAbs, err := filepath.Abs(*reportPath)
	if err != nil {
		return fail(err)
	}
	htmlAbs, err := filepath.Abs(*htmlPath)
	if err != nil {
		return fail(err)
	}
	if reportAbs == htmlAbs {
		return fail(errors.New("report and HTML paths must differ"))
	}
	for _, path := range []string{reportAbs, htmlAbs} {
		if _, err := os.Lstat(path); !errors.Is(err, os.ErrNotExist) {
			return fail(fmt.Errorf("refusing existing or inaccessible output %s", path))
		}
	}
	file, err := os.Open(*input)
	if err != nil {
		return fail(err)
	}
	data, err := io.ReadAll(io.LimitReader(file, maxHistoryBytes+1))
	closeErr := file.Close()
	if err != nil {
		return fail(err)
	}
	if closeErr != nil {
		return fail(closeErr)
	}
	history, err := decodeHistory(data)
	if err != nil {
		return fail(err)
	}
	report, details, err := checkHistory(history, time.Duration(*timeout)*time.Millisecond)
	if err != nil {
		return fail(err)
	}
	digest := sha256.Sum256(data)
	report.HistorySHA256 = hex.EncodeToString(digest[:])
	encoded, err := json.Marshal(report)
	if err != nil {
		return fail(err)
	}
	encoded = append(encoded, '\n')
	for _, path := range []string{reportAbs, htmlAbs} {
		if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
			return fail(err)
		}
	}
	html, err := os.OpenFile(htmlAbs, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return fail(err)
	}
	renderErr := porcupine.Visualize(details.Model, details.Info, html)
	closeErr = html.Close()
	if renderErr != nil {
		return fail(renderErr)
	}
	if closeErr != nil {
		return fail(closeErr)
	}
	output, err := os.OpenFile(reportAbs, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return fail(err)
	}
	_, err = output.Write(encoded)
	closeErr = output.Close()
	if err != nil {
		return fail(err)
	}
	if closeErr != nil {
		return fail(closeErr)
	}
	_, _ = stdout.Write(encoded)
	if report.Verdict != string(porcupine.Ok) {
		return 1
	}
	return 0
}
