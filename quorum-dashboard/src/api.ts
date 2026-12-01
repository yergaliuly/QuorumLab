export type Action =
  | 'START'
  | 'PUT'
  | 'GET'
  | 'KILL_LEADER'
  | 'ISOLATE_LEADER'
  | 'HEAL'
  | 'RESTART_ALL'
  | 'CHECK'
  | 'REPLAY'
  | 'DEMO';
export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
export type RecordValue = { [key: string]: Json };
export interface NodeObservation {
  id: string;
  online: boolean;
  observedAt: string;
  status?: RecordValue;
  error?: string;
}
export interface HistoryOperation {
  id: number;
  call: number;
  return: number | null;
  command: {
    operation: string;
    key: string;
    valueBase64: string;
    request?: { clientId: string; sequence: number } | null;
  };
  result: { code: string; revision: number; valueBase64?: string | null } | null;
}
export interface State {
  busy: boolean;
  generation: number;
  phase: string;
  action: string;
  error: string;
  steps: { id: string; title: string; passed: boolean; detail: string; observedAt?: string }[];
  lab: {
    live: boolean;
    nodes: NodeObservation[];
    sampledAt?: string;
    lastValue: string;
    history: HistoryOperation[];
    checker: RecordValue;
    replay: RecordValue;
    observerError?: string;
  };
}
export interface TraceEvent {
  sequence: number;
  timeNanos: number;
  order: number;
  kind: string;
  node: string;
  payload: string;
}
export interface ReplayPage {
  seed: number;
  offset: number;
  pageSize: number;
  total: number;
  events: TraceEvent[];
  manifest: RecordValue;
  checker: RecordValue;
  history: Json;
  verification: RecordValue;
}
export interface Evidence {
  kind: string;
  release: string;
  acceptance: RecordValue;
  benchmarks: RecordValue;
  hardware: RecordValue;
}
export interface LabApi {
  state(): Promise<State>;
  action(action: Action): Promise<{ accepted: boolean }>;
  replay(seed: number, offset: number): Promise<ReplayPage>;
  evidence(): Promise<Evidence>;
}
export function record(value: unknown): RecordValue {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? (value as RecordValue)
    : {};
}
export function numeric(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : undefined;
}
export function decodeState(value: unknown): State {
  const root = record(value),
    lab = record(root.lab);
  const integer = (v: unknown) => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
  const object = (v: unknown) => v !== null && typeof v === 'object' && !Array.isArray(v);
  if (
    typeof root.busy !== 'boolean' ||
    !integer(root.generation) ||
    !['IDLE', 'RUNNING', 'DONE', 'FAILED'].includes(String(root.phase)) ||
    typeof root.action !== 'string' ||
    typeof root.error !== 'string' ||
    !Array.isArray(root.steps) ||
    typeof lab.live !== 'boolean' ||
    typeof lab.lastValue !== 'string' ||
    !Array.isArray(lab.nodes) ||
    lab.nodes.length > 3 ||
    !Array.isArray(lab.history) ||
    !object(lab.checker) ||
    !object(lab.replay)
  )
    throw new Error('Неверный формат состояния API');
  const ids = new Set<string>();
  for (const item of lab.nodes) {
    const node = record(item),
      status = record(node.status);
    if (
      !['n0', 'n1', 'n2'].includes(String(node.id)) ||
      ids.has(String(node.id)) ||
      typeof node.online !== 'boolean' ||
      typeof node.observedAt !== 'string' ||
      !Number.isFinite(Date.parse(node.observedAt))
    )
      throw new Error('Неверный формат наблюдения узла');
    ids.add(String(node.id));
    if (node.online) {
      if (!['STARTING', 'FOLLOWER', 'CANDIDATE', 'LEADER', 'FAILED'].includes(String(status.role)))
        throw new Error('Неверная роль узла');
      if (status.role !== 'STARTING' && status.role !== 'FAILED')
        for (const field of ['term', 'lastLogIndex', 'commitIndex', 'lastApplied', 'snapshotIndex'])
          if (!integer(status[field])) throw new Error('Индекс или term нельзя представить точно');
    }
  }
  for (const raw of root.steps) {
    const step = record(raw);
    if (
      typeof step.id !== 'string' ||
      typeof step.title !== 'string' ||
      typeof step.detail !== 'string' ||
      typeof step.passed !== 'boolean'
    )
      throw new Error('Неверный формат шага');
  }
  for (const raw of lab.history) {
    const item = record(raw),
      command = record(item.command),
      result = record(item.result);
    if (
      !integer(item.id) ||
      !integer(item.call) ||
      (item.return !== null && !integer(item.return)) ||
      !['GET', 'PUT', 'DELETE', 'CAS'].includes(String(command.operation)) ||
      typeof command.key !== 'string' ||
      (item.result !== null && (typeof result.code !== 'string' || !integer(result.revision)))
    )
      throw new Error('Неверный формат истории');
  }
  return value as State;
}
async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, {
    ...init,
    signal: AbortSignal.timeout(8000),
    cache: 'no-store',
  });
  let value: unknown;
  try {
    value = await response.json();
  } catch {
    throw new Error(`API вернул не JSON (HTTP ${response.status})`);
  }
  if (!response.ok) throw new Error(String(record(value).error ?? `HTTP ${response.status}`));
  return value as T;
}
export const defaultApi: LabApi = {
  state: async () => decodeState(await request<unknown>('/api/state')),
  action: (action) =>
    request('/api/action', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-QuorumLab-Control': '1' },
      body: JSON.stringify({ action }),
    }),
  replay: (seed, offset) => request(`/api/replay?seed=${seed}&offset=${offset}`),
  evidence: () => request('/api/evidence'),
};
