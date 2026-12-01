import { useEffect, useState } from 'react';
import type { Action, LabApi, ReplayPage, TraceEvent } from './api';
import { message, shown } from './format';

export function ChaosPanel({
  api,
  busy,
  run,
  generation,
  phase,
}: {
  api: LabApi;
  busy: boolean;
  run: (action: Action) => Promise<void>;
  generation: number;
  phase: string;
}) {
  const [seed, setSeed] = useState(0),
    [offset, setOffset] = useState(0);
  const [page, setPage] = useState<ReplayPage>();
  const [error, setError] = useState('');
  const [selected, setSelected] = useState<TraceEvent>();
  useEffect(() => {
    let current = true;
    setPage(undefined);
    setSelected(undefined);
    setError('');
    void api.replay(seed, offset).then(
      (value) => {
        if (current) setPage(value);
      },
      (e) => {
        if (current) setError(message(e));
      },
    );
    return () => {
      current = false;
    };
  }, [api, seed, offset, generation, phase]);
  return (
    <section className="chaos">
      <div className="section-title">
        <div>
          <h1>Можно ли повторить сбой?</h1>
          <p>
            Симулятор сохранил десять сценариев сбоев. Он умеет повторять каждое событие в том же
            порядке — это помогает воспроизвести и исправить ошибку.
          </p>
        </div>
        <button className="primary" disabled={busy} onClick={() => void run('REPLAY')}>
          Повторить 10 сценариев
        </button>
      </div>
      <div className="trace-toolbar">
        <label>
          Сохранённый сценарий{' '}
          <select
            value={seed}
            onChange={(event) => {
              setSeed(Number(event.target.value));
              setOffset(0);
            }}
          >
            {Array.from({ length: 10 }, (_, i) => (
              <option key={i} value={i}>
                Сценарий {i + 1} (seed {i})
              </option>
            ))}
          </select>
        </label>
        <span>
          Проверка в этом запуске:{' '}
          <strong>{shown(page?.verification.detail ?? 'Загрузка…')}</strong>
        </span>
        <span>Результат в архиве: {shown(page?.manifest.outcome)}</span>
      </div>
      {error && (
        <div role="alert" className="error-banner">
          {error}
        </div>
      )}
      <div className="trace-layout">
        <div>
          <div className="table-scroll trace-table">
            <table>
              <thead>
                <tr>
                  <th>№</th>
                  <th>Время модели, нс</th>
                  <th>Узел</th>
                  <th>Событие</th>
                </tr>
              </thead>
              <tbody>
                {page?.events.map((event) => (
                  <tr
                    key={event.sequence}
                    className={selected?.sequence === event.sequence ? 'selected' : ''}
                  >
                    <td>
                      <button
                        className="event-select"
                        aria-label={`Событие ${event.sequence}`}
                        onClick={() => setSelected(event)}
                      >
                        {event.sequence}
                      </button>
                    </td>
                    <td>{event.timeNanos}</td>
                    <td>{event.node}</td>
                    <td>{event.kind}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className="pagination">
            <button disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - 200))}>
              Назад
            </button>
            <span>
              {page
                ? `${page.total === 0 ? 0 : offset + 1}–${Math.min(offset + page.events.length, page.total)} / ${page.total}`
                : 'Загрузка…'}
            </span>
            <button
              disabled={!page || offset + 200 >= page.total}
              onClick={() => setOffset(offset + 200)}
            >
              Далее
            </button>
          </div>
        </div>
        <aside className="event-detail">
          <h4>{selected ? `Событие ${selected.sequence}` : 'Данные события'}</h4>
          <p>
            {selected
              ? `${selected.kind}; узел ${selected.node}; порядок ${selected.order}`
              : 'Нажмите номер события в таблице, чтобы увидеть его исходные данные.'}
          </p>
          <pre>{selected ? formatPayload(selected.payload) : 'Событие ещё не выбрано'}</pre>
        </aside>
      </div>
      <details>
        <summary>Исходный отчёт проверки и история сценария</summary>
        <pre>{JSON.stringify({ checker: page?.checker, history: page?.history }, null, 2)}</pre>
      </details>
      <p className="scope-note">
        Нажмите «Повторить 10 сценариев», чтобы запустить проверку. NOT_RUN означает «ещё не
        запускали»; MATCH — события совпали точно; PASS — проверки сценария пройдены. Seed — число,
        по которому симулятор воспроизводит случайные решения. Здесь используется модель сети и
        диска; живые серверы показаны во вкладке «Эксперимент».
      </p>
    </section>
  );
}
function formatPayload(value: string) {
  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return value;
  }
}
