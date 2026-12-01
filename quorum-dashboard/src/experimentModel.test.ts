import { describe, expect, it } from 'vitest';
import type { State } from './api';
import { explainStep, getDemoOutcome } from './experimentModel';

function completed(): State {
  return {
    busy: false,
    generation: 1,
    action: 'DEMO',
    phase: 'DONE',
    error: '',
    steps: Array.from({ length: 15 }, (_, i) => ({
      id: String(i),
      title: 'Step',
      passed: true,
      detail: '',
    })),
    lab: {
      live: true,
      nodes: [],
      history: [],
      lastValue: '200',
      checker: { verdict: 'Ok' },
      replay: { detail: 'MATCH / PASS' },
    },
  };
}
describe('demo evidence, not generic command success', () => {
  it('requires all the actual evidence together', () => {
    expect(getDemoOutcome(completed())).toBe('passed');
    for (const mutate of [
      (s: State) => {
        s.lab.lastValue = '100';
      },
      (s: State) => {
        s.lab.checker.verdict = 'Unknown';
      },
      (s: State) => {
        s.lab.replay.detail = 'MISMATCH';
      },
      (s: State) => {
        s.steps.pop();
      },
    ]) {
      const current = completed();
      mutate(current);
      expect(getDemoOutcome(current)).toBe('incomplete');
    }
  });
  it('does not equate a completed manual command with a completed experiment', () => {
    const current = completed();
    current.action = 'GET';
    expect(getDemoOutcome(current)).toBe('pending');
    expect(getDemoOutcome()).toBe('pending');
  });
  it('preserves busy and failed states even if old outputs look successful', () => {
    const current = completed();
    current.busy = true;
    current.phase = 'RUNNING';
    expect(getDemoOutcome(current)).toBe('running');
    current.steps[2]!.passed = false;
    expect(getDemoOutcome(current)).toBe('failed');
    current.steps[2]!.passed = true;
    current.phase = 'FAILED';
    expect(getDemoOutcome(current)).toBe('failed');
  });
  it('never translates a failed known step into a successful explanation', () => {
    const copy = explainStep({
      id: 'put',
      title: 'PUT failed',
      detail: 'disk failure',
      passed: false,
    });
    expect(copy.title).toContain('PUT failed');
    expect(copy.title).not.toContain('записано');
  });
  it('uses the actual read after a manual restart instead of the automatic demo value', () => {
    const copy = explainStep({
      id: 'read-after-recovery',
      title: 'GET account/A = 100',
      detail: '',
      passed: true,
    });
    expect(copy.title).toContain('100');
    expect(copy.title).not.toContain('200');
  });
});
