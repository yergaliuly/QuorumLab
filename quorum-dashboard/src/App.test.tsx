import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import type { LabApi, State } from './api';

afterEach(cleanup);
function state(): State {
  return {
    busy: false,
    generation: 0,
    phase: 'IDLE',
    action: '',
    error: '',
    steps: [],
    lab: {
      live: true,
      lastValue: '100',
      sampledAt: new Date().toISOString(),
      history: [],
      checker: {},
      replay: {},
      nodes: [
        {
          id: 'n0',
          online: true,
          observedAt: new Date().toISOString(),
          status: {
            role: 'LEADER',
            term: 7,
            lastLogIndex: 12,
            commitIndex: 11,
            lastApplied: 10,
            snapshotIndex: 0,
          },
        },
        {
          id: 'n1',
          online: false,
          observedAt: new Date().toISOString(),
          error: 'Connection refused',
        },
        {
          id: 'n2',
          online: true,
          observedAt: new Date().toISOString(),
          status: {
            role: 'FOLLOWER',
            term: 7,
            lastLogIndex: 11,
            commitIndex: 11,
            lastApplied: 11,
            snapshotIndex: 0,
          },
        },
      ],
    },
  };
}
function api(value = state()): LabApi {
  return {
    state: vi.fn().mockResolvedValue(value),
    action: vi.fn().mockResolvedValue({ accepted: true }),
    replay: vi.fn().mockResolvedValue({
      seed: 0,
      offset: 0,
      pageSize: 200,
      total: 0,
      events: [],
      manifest: {},
      checker: {},
      history: [],
      verification: { detail: 'NOT_RUN' },
    }),
    evidence: vi.fn().mockResolvedValue({
      kind: 'Archived M8',
      release: 'https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0',
      acceptance: {},
      benchmarks: {},
      hardware: {},
    }),
  };
}
describe('live observations and actions', () => {
  it('starts a first-time experiment with one explained primary action and collapsed manual controls', async () => {
    const current = state();
    current.lab = { ...current.lab, live: false, nodes: [], lastValue: '' };
    const client = api(current);
    render(<App api={client} />);
    const start = await screen.findByRole('button', { name: 'Запустить эксперимент' });
    expect(
      screen.getByRole('heading', { name: 'Переживёт ли запись отказ сервера?' }),
    ).toBeTruthy();
    expect(screen.getByText('Управлять вручную').closest('details')?.open).toBe(false);
    // jsdom's role query includes descendants of closed native details.
    expect(screen.getByRole('button', { name: 'Остановить лидера' }).closest('details')?.open).toBe(
      false,
    );
    expect(screen.getByLabelText('Последнее подтверждённое значение').textContent).toBe('—');
    fireEvent.click(start);
    await waitFor(() => expect(client.action).toHaveBeenCalledWith('DEMO'));
  });
  it('explains Unknown instead of using an unexplained successful-looking verdict', async () => {
    const current = state();
    current.lab.checker = { verdict: 'Unknown' };
    current.phase = 'DONE';
    current.action = 'CHECK';
    render(<App api={api(current)} />);
    expect(await screen.findByText('Проверка не дала ответа')).toBeTruthy();
    expect(screen.queryByText('Эксперимент пройден')).toBeNull();
  });
  it('only celebrates the complete verified demo, not a partial DONE state', async () => {
    const current = state();
    current.action = 'DEMO';
    current.phase = 'DONE';
    current.lab.lastValue = '200';
    current.lab.checker = { verdict: 'Ok' };
    current.lab.replay = { detail: 'MATCH / PASS' };
    current.steps = Array.from({ length: 14 }, (_, i) => ({
      id: `${i}`,
      title: 'step',
      passed: true,
      detail: '',
    }));
    const client = api(current);
    const view = render(<App api={client} />);
    await screen.findByText('Проверка результата не завершена');
    expect(screen.queryByText('Эксперимент пройден')).toBeNull();
    view.unmount();
    current.steps.push({ id: 'evidence', title: 'step', passed: true, detail: '' });
    render(<App api={api(current)} />);
    expect(await screen.findByText('Эксперимент пройден')).toBeTruthy();
  });
  it('shows actual term and distinguishes the unavailable node', async () => {
    render(<App api={api()} />);
    expect(await screen.findByText('LEADER')).toBeTruthy();
    expect(screen.getByText('Connection refused')).toBeTruthy();
    expect(screen.getByRole('region', { name: 'Узел n0' }).textContent).toContain('7');
    expect(screen.getByRole('region', { name: 'Узел n1' }).textContent).not.toContain('FOLLOWER');
    expect(screen.getByLabelText('Последнее подтверждённое значение').textContent).toBe('100');
  });
  it('sends only the chosen action, prevents a second click and exposes action failure', async () => {
    const client = api();
    let reject: (e: Error) => void = () => {};
    client.action = vi.fn().mockImplementation(
      () =>
        new Promise((_, fail) => {
          reject = fail;
        }),
    );
    render(<App api={client} />);
    await screen.findByText('LEADER');
    fireEvent.click(screen.getByText('Управлять вручную'));
    const button = screen.getByRole('button', { name: 'Остановить лидера' });
    fireEvent.click(button);
    fireEvent.click(button);
    expect(client.action).toHaveBeenCalledTimes(1);
    expect(client.action).toHaveBeenCalledWith('KILL_LEADER');
    reject(new Error('Сервис занят'));
    expect(await screen.findByRole('alert')).toHaveProperty(
      'textContent',
      expect.stringContaining('Сервис занят'),
    );
  });
  it('does not present a checker Unknown or failed demo as success', async () => {
    const current = state();
    current.phase = 'FAILED';
    current.error = 'History checker exceeded budget';
    current.lab.checker = { verdict: 'Unknown' };
    render(<App api={api(current)} />);
    expect(await screen.findByRole('alert')).toHaveProperty(
      'textContent',
      expect.stringContaining('History checker exceeded budget'),
    );
    expect(screen.getByLabelText('Вердикт истории').textContent).toBe('Unknown');
  });
  it('marks old samples stale even when the node once reported leader', async () => {
    const current = state();
    current.lab.nodes[0]!.observedAt = '2000-01-01T00:00:00Z';
    render(<App api={api(current)} />);
    await screen.findByText('LEADER');
    expect(screen.getByRole('region', { name: 'Узел n0' }).textContent).toContain(
      'Устаревшее наблюдение',
    );
  });
  it('keeps polling failures visible instead of replacing them with healthy mock data', async () => {
    const client = api();
    client.state = vi.fn().mockRejectedValue(new Error('API недоступен'));
    render(<App api={client} />);
    expect(await screen.findByRole('alert')).toHaveProperty(
      'textContent',
      expect.stringContaining('API недоступен'),
    );
    expect(screen.queryByText('LEADER')).toBeNull();
  });
});
describe('saved trace', () => {
  it('supports keyboard navigation between the three tabs', async () => {
    render(<App api={api()} />);
    await screen.findByText('LEADER');
    const live = screen.getByRole('tab', { name: 'Эксперимент' });
    live.focus();
    fireEvent.keyDown(live, { key: 'ArrowRight' });
    expect(screen.getByRole('tab', { name: 'Повтор событий' }).getAttribute('aria-selected')).toBe(
      'true',
    );
    expect(document.activeElement).toBe(screen.getByRole('tab', { name: 'Повтор событий' }));
    fireEvent.keyDown(document.activeElement!, { key: 'End' });
    expect(
      screen.getByRole('tab', { name: 'Проверки проекта' }).getAttribute('aria-selected'),
    ).toBe('true');
  });
  it('derives benchmark numbers from the loaded manifest instead of decorative constants', async () => {
    const client = api();
    client.evidence = vi.fn().mockResolvedValue({
      kind: 'Archived',
      release: 'https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0',
      acceptance: { scenarios: [] },
      hardware: {},
      benchmarks: {
        executed: 72,
        results: [
          {
            config: { concurrency: 32, valueBytes: 1024, readPercent: 0, leaderFailure: false },
            throughputAndLatency: { writesPerSecond: 33.3, p95Nanos: 1234000000 },
          },
        ],
      },
    });
    render(<App api={client} />);
    await screen.findByText('LEADER');
    fireEvent.click(screen.getByRole('tab', { name: 'Проверки проекта' }));
    expect(await screen.findByLabelText('Target throughput')).toHaveProperty(
      'textContent',
      '33,3 / с',
    );
    expect(screen.getByLabelText('Target p95').textContent).toBe('1234 мс');
  });
  it('labels an unverified saved trace and safely renders a payload as text', async () => {
    const client = api();
    client.replay = vi.fn().mockResolvedValue({
      seed: 0,
      offset: 0,
      pageSize: 200,
      total: 1,
      events: [
        {
          sequence: 0,
          timeNanos: 20,
          order: 1,
          kind: 'event',
          node: 'a',
          payload: '<script>alert(1)</script>',
        },
      ],
      manifest: { outcome: 'PASS' },
      checker: { verdict: 'LINEARIZABLE' },
      history: [],
      verification: { detail: 'NOT_RUN' },
    });
    render(<App api={client} />);
    await screen.findByText('LEADER');
    fireEvent.click(screen.getByRole('tab', { name: 'Повтор событий' }));
    expect(await screen.findByText('NOT_RUN')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Событие 0' }));
    expect(screen.getByText('<script>alert(1)</script>')).toBeTruthy();
    expect(document.querySelector('script')).toBeNull();
    await waitFor(() => expect(client.replay).toHaveBeenCalledWith(0, 0));
  });
});
