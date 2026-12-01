import { describe, expect, it } from 'vitest';
import { decodeState } from './api';
const valid = () => ({
  busy: false,
  generation: 0,
  phase: 'IDLE',
  action: '',
  error: '',
  steps: [],
  lab: { live: false, lastValue: '', history: [], checker: {}, replay: {}, nodes: [] },
});
describe('boundary validation', () => {
  it('requires complete visible state rather than assuming missing data is healthy', () => {
    expect(decodeState(valid())).toEqual(valid());
    for (const bad of [
      null,
      {},
      { ...valid(), steps: [{}] },
      { ...valid(), lab: { ...valid().lab, history: [{}] } },
      {
        ...valid(),
        lab: { ...valid().lab, nodes: [{ id: 'n0', online: true, observedAt: 'invalid' }] },
      },
    ])
      expect(() => decodeState(bad)).toThrow();
  });
  it('rejects a log index which JavaScript cannot represent exactly', () => {
    expect(() =>
      decodeState({
        ...valid(),
        lab: {
          ...valid().lab,
          nodes: [
            {
              id: 'n0',
              online: true,
              observedAt: new Date().toISOString(),
              status: {
                role: 'LEADER',
                term: 1,
                lastLogIndex: 9007199254740992,
                commitIndex: 0,
                lastApplied: 0,
                snapshotIndex: 0,
              },
            },
          ],
        },
      }),
    ).toThrow();
  });
});
