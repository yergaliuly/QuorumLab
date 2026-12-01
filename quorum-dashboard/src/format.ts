import { numeric } from './api';
export const message = (error: unknown) => (error instanceof Error ? error.message : String(error));
export const shown = (value: unknown) =>
  value === undefined || value === null || value === '' ? '—' : String(value);
export const number = (value: unknown) => numeric(value)?.toLocaleString('ru-RU') ?? '—';
export const bytes = (value: unknown) =>
  numeric(value) === undefined ? '—' : `${(Number(value) / 1024 / 1024).toFixed(1)} MiB`;
