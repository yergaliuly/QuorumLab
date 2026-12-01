package main

import (
	"github.com/anishathalye/porcupine"
	"testing"
	"time"
)

func pointer[T any](v T) *T                     { return &v }
func request(client string, seq int64) *Request { return &Request{ClientID: client, Sequence: seq} }

const clientA = "00000000-0000-0001-0000-000000000001"
const clientB = "00000000-0000-0001-0000-000000000002"

func put(client string, seq int64, value string) Command {
	return Command{Operation: "PUT", Key: "x", ValueBase64: value, Request: request(client, seq)}
}
func get() Command { return Command{Operation: "GET", Key: "x"} }
func result(code string, revision int64, value *string) *Result {
	return &Result{Code: code, Revision: revision, ValueBase64: value}
}
func operation(id, call, returned int64, command Command, output *Result) Operation {
	var end *int64
	if returned > 0 {
		end = pointer(returned)
	}
	return Operation{ID: id, Call: call, Return: end, Command: command, Result: output}
}
func check(t *testing.T, want porcupine.CheckResult, operations ...Operation) {
	t.Helper()
	history := History{Schema: 1, MaxSessions: 2, Operations: operations}
	report, _, err := checkHistory(history, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	if report.Verdict != string(want) {
		t.Fatalf("want %s got %+v", want, report)
	}
}
func TestAcknowledgedPutCannotDisappear(t *testing.T) {
	a := operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 2, nil))
	check(t, porcupine.Ok, a, operation(2, 3, 4, get(), result("OK", 2, pointer("AQ=="))))
	check(t, porcupine.Illegal, a, operation(2, 3, 4, get(), result("KEY_NOT_FOUND", 0, nil)))
}
func TestUnknownMayApplyAfterTimeoutOrNotApply(t *testing.T) {
	unknown := operation(1, 1, 0, put(clientA, 1, "AQ=="), nil)
	check(t, porcupine.Ok, unknown, operation(2, 2, 3, get(), result("KEY_NOT_FOUND", 0, nil)))
	check(t, porcupine.Ok, unknown, operation(2, 2, 3, get(), result("OK", 7, pointer("AQ=="))))
	// Timeout is not a return event: the unknown PUT may take effect after this completed read.
	check(t, porcupine.Ok, unknown, operation(2, 2, 3, get(), result("KEY_NOT_FOUND", 0, nil)), operation(3, 4, 5, get(), result("OK", 7, pointer("AQ=="))))
	check(t, porcupine.Illegal, unknown, operation(2, 2, 3, get(), result("OK", 7, pointer("Ag=="))))
}
func TestUnknownRevisionCanBeConstrainedByLaterCasAndRetry(t *testing.T) {
	cas := Command{Operation: "CAS", Key: "x", ExpectedRevision: 7, ValueBase64: "Ag==", Request: request(clientB, 1)}
	check(t, porcupine.Ok, operation(1, 1, 0, put(clientA, 1, "AQ=="), nil), operation(2, 2, 3, cas, result("OK", 9, nil)),
		operation(3, 4, 5, put(clientA, 1, "AQ=="), result("OK", 7, nil)), operation(4, 6, 7, get(), result("OK", 9, pointer("Ag=="))))
}
func TestCachedCasAfterOverwriteDoesNotExecuteAgain(t *testing.T) {
	cas := Command{Operation: "CAS", Key: "x", ExpectedRevision: 2, ValueBase64: "Ag==", Request: request(clientA, 2)}
	prefix := []Operation{operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 2, nil)), operation(2, 3, 4, cas, result("OK", 3, nil)), operation(3, 5, 6, put(clientB, 1, "Aw=="), result("OK", 4, nil))}
	check(t, porcupine.Ok, append(prefix, operation(4, 7, 8, cas, result("OK", 3, nil)), operation(5, 9, 10, get(), result("OK", 4, pointer("Aw=="))))...)
	check(t, porcupine.Illegal, append(prefix, operation(4, 7, 8, cas, result("CAS_MISMATCH", 4, nil)))...)
}
func TestDeleteTombstoneAndFailedCasConsumeSequence(t *testing.T) {
	deletion := Command{Operation: "DELETE", Key: "x", Request: request(clientA, 2)}
	cas := Command{Operation: "CAS", Key: "x", ExpectedRevision: 0, ValueBase64: "Ag==", Request: request(clientA, 3)}
	check(t, porcupine.Ok, operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 2, nil)), operation(2, 3, 4, deletion, result("OK", 4, nil)),
		operation(3, 5, 6, get(), result("KEY_NOT_FOUND", 4, nil)), operation(4, 7, 8, cas, result("CAS_MISMATCH", 4, nil)), operation(5, 9, 10, put(clientA, 4, "Aw=="), result("OK", 6, nil)))
}
func TestGlobalSessionsAndRevisionPreventPerKeyPartition(t *testing.T) {
	other := put(clientA, 1, "Ag==")
	other.Key = "y"
	check(t, porcupine.Ok, operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 2, nil)), operation(2, 3, 4, other, result("REQUEST_CONFLICT", 0, nil)))
	check(t, porcupine.Illegal, operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 3, nil)), operation(2, 3, 4, put(clientB, 1, "Ag=="), result("OK", 2, nil)))
}
func TestSequenceErrorsAndCapacityLeaveStateUnchanged(t *testing.T) {
	ops := []Operation{operation(1, 1, 2, put(clientA, 2, "AQ=="), result("OUT_OF_ORDER", 0, nil)), operation(2, 3, 4, put(clientA, 1, "AQ=="), result("OK", 2, nil)),
		operation(3, 5, 6, put(clientA, 3, "AQ=="), result("OUT_OF_ORDER", 0, nil)), operation(4, 7, 8, put(clientA, 2, "Ag=="), result("OK", 4, nil)),
		operation(5, 9, 10, put(clientA, 1, "AQ=="), result("STALE_SEQUENCE", 0, nil)), operation(6, 11, 12, put(clientB, 1, "Aw=="), result("OK", 7, nil)),
		operation(7, 13, 14, put("00000000-0000-0001-0000-000000000003", 1, "AA=="), result("SESSION_LIMIT", 0, nil))}
	check(t, porcupine.Ok, ops...)
}
func TestConcurrentWritesPermitOnlyAnOverlappingOrder(t *testing.T) {
	check(t, porcupine.Ok, operation(1, 1, 4, put(clientA, 1, "AQ=="), result("OK", 3, nil)), operation(2, 2, 3, put(clientB, 1, "Ag=="), result("OK", 2, nil)),
		operation(3, 5, 6, get(), result("OK", 3, pointer("AQ=="))))
}
