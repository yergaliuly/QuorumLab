package main

import (
	"github.com/anishathalye/porcupine"
	"os"
	"testing"
	"time"
)

func TestActualThirtyTwoClientWriteHistoryFinishesWithinBudget(t *testing.T) {
	data, err := os.ReadFile("testdata/concurrent-writes.json")
	if err != nil {
		t.Fatal(err)
	}
	history, err := decodeHistory(data)
	if err != nil {
		t.Fatal(err)
	}
	report, _, err := checkHistory(history, 5*time.Second)
	if err != nil || report.Verdict != "Ok" {
		t.Fatalf("413-operation actual history: %+v %v", report, err)
	}
}

func TestActualReadHeavyFailoverHistoryFinishesWithinBudget(t *testing.T) {
	data, err := os.ReadFile("testdata/concurrent-reads.json")
	if err != nil {
		t.Fatal(err)
	}
	history, err := decodeHistory(data)
	if err != nil {
		t.Fatal(err)
	}
	report, _, err := checkHistory(history, 5*time.Second)
	if err != nil || report.Verdict != "Ok" {
		t.Fatalf("355-operation actual history: %+v %v", report, err)
	}
}

func TestReadObligationsArePerKeyAndCountRepeatedObservations(t *testing.T) {
	readOther := get()
	readOther.Key = "y"
	writeOther := put(clientB, 1, "Ag==")
	writeOther.Key = "y"
	check(t, porcupine.Ok,
		operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", 2, nil)),
		operation(2, 3, 4, readOther, result("KEY_NOT_FOUND", 0, nil)),
		operation(3, 5, 6, readOther, result("KEY_NOT_FOUND", 0, nil)),
		operation(4, 7, 8, writeOther, result("OK", 4, nil)),
		operation(5, 9, 10, get(), result("OK", 2, pointer("AQ=="))))
	check(t, porcupine.Illegal,
		operation(1, 1, 2, writeOther, result("OK", 2, nil)),
		operation(2, 3, 4, readOther, result("KEY_NOT_FOUND", 0, nil)))
}

// Compare the pruned search with the unchanged full model, including illegal outputs,
// overlap, real-time ordering, unknown writes and a late cached result after an overwrite.
func TestRevisionPruningAgreesWithUnprunedModel(t *testing.T) {
	cases := []History{}
	for _, overlap := range []bool{false, true} {
		for _, a := range []int64{2, 3} {
			for _, b := range []int64{2, 3} {
				for _, r := range []int64{2, 3} {
					for _, value := range []string{"AQ==", "Ag==", "Aw=="} {
						x := operation(1, 1, 2, put(clientA, 1, "AQ=="), result("OK", a, nil))
						y := operation(2, 3, 4, put(clientB, 1, "Ag=="), result("OK", b, nil))
						if overlap {
							x.Return = pointer(int64(4))
							y.Call = 2
							y.Return = pointer(int64(3))
						}
						cases = append(cases, History{1, 2, []Operation{x, y, operation(3, 5, 6, get(), result("OK", r, pointer(value)))}})
					}
				}
			}
		}
	}
	for _, revision := range []int64{2, 3, 4} {
		cases = append(cases, History{1, 2, []Operation{
			operation(1, 1, 0, put(clientA, 1, "AQ=="), nil),
			operation(2, 2, 3, put(clientB, 1, "Ag=="), result("OK", 3, nil)),
			operation(3, 4, 5, put(clientA, 1, "AQ=="), result("OK", revision, nil)),
			operation(4, 6, 7, get(), result("OK", 3, pointer("Ag=="))),
		}})
	}
	for i, h := range cases {
		ops := []porcupine.Operation{}
		for j, op := range h.Operations {
			end := int64(8)
			if op.Return != nil {
				end = *op.Return
			}
			ops = append(ops, porcupine.Operation{ClientId: j, Input: op.Command, Output: op.Result, Call: op.Call, Return: end})
		}
		expected, _ := porcupine.CheckOperationsVerbose(makeModelWithPruning(h, false), ops, time.Second)
		actual, _ := porcupine.CheckOperationsVerbose(makeModel(h), ops, time.Second)
		if expected == porcupine.Unknown || actual != expected {
			t.Fatalf("case%d pruned=%s full=%s", i, actual, expected)
		}
	}
}
