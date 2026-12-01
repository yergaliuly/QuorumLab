import { numeric, record } from './api';
import type { NodeObservation, State } from './api';
import { shown, number, bytes } from './format';
import { explainStep } from './experimentModel';
import { ServerIcon } from './ServerIcon';

const roles: Record<string, [string, string]> = {
  LEADER: ['Лидер', 'Координирует записи'],
  FOLLOWER: ['Участник', 'Хранит журнал и голосует'],
  CANDIDATE: ['Кандидат', 'Собирает голоса на выборах'],
  FAILED: ['Ошибка узла', 'Узел остановил работу'],
};
export function NodePanel({
  node,
  now,
  disconnected,
}: {
  node: NodeObservation;
  now: number;
  disconnected: boolean;
}) {
  const s = node.status ?? {};
  const stale =
    disconnected ||
    !Number.isFinite(Date.parse(node.observedAt)) ||
    now - Date.parse(node.observedAt) > 5000;
  const last = numeric(s.lastLogIndex) ?? 0,
    base = numeric(s.snapshotIndex) ?? 0,
    commit = numeric(s.commitIndex) ?? 0,
    applied = numeric(s.lastApplied) ?? 0;
  const indexes = Array.from(
    { length: Math.min(12, Math.max(0, last - base)) },
    (_, i) => Math.max(base + 1, last - 11) + i,
  );
  const process = record(s.process),
    wal = record(s.walIo);
  const role = roles[String(s.role)] ?? ['Роль неизвестна', 'Нет данных о роли'];
  const label = node.id.match(/^n([0-2])$/) ? `Сервер ${Number(node.id.slice(1)) + 1}` : node.id;
  return (
    <section
      className={
        'node ' + (!node.online ? 'offline' : stale ? 'stale' : s.role === 'LEADER' ? 'leader' : '')
      }
      aria-label={`Узел ${node.id}`}
    >
      <ServerIcon />
      <h3>
        {label} <small>{node.id}</small>
      </h3>
      <span className="role">
        {!node.online ? 'Недоступен' : stale ? 'Нет свежих данных' : role[0]}
      </span>
      <details className="node-details">
        <summary>Подробнее</summary>
        <p className="node-purpose">
          {!node.online
            ? 'Сервис не получил ответ'
            : stale
              ? `Последняя роль: ${role[0].toLowerCase()}`
              : role[1]}
        </p>
        {stale && node.online && <p className="stale-note">Устаревшее наблюдение</p>}
        {!node.online ? (
          <p className="node-unavailable">{node.error || 'Нет текущего наблюдения'}</p>
        ) : (
          <>
            <dl className="node-numbers">
              <div>
                <dt>Роль в API</dt>
                <dd>{shown(s.role)}</dd>
              </div>
              <div>
                <dt>
                  Раунд выборов <small>term</small>
                </dt>
                <dd>{number(s.term)}</dd>
              </div>
              <div>
                <dt>
                  Записано на диск <small>log index</small>
                </dt>
                <dd>{number(s.lastLogIndex)}</dd>
              </div>
              <div>
                <dt>
                  Подтверждено <small>commit index</small>
                </dt>
                <dd>{number(s.commitIndex)}</dd>
              </div>
              <div>
                <dt>
                  Применено к данным <small>applied index</small>
                </dt>
                <dd>{number(s.lastApplied)}</dd>
              </div>
            </dl>
            <div className="log-strip" aria-label={`Последние durable индексы ${node.id}`}>
              {indexes.map((index) => (
                <span
                  key={index}
                  className={
                    index <= applied ? 'applied' : index <= commit ? 'committed' : 'durable'
                  }
                  title={`Запись ${index}: ${index <= applied ? 'применена' : index <= commit ? 'подтверждена' : 'сохранена на диск'}`}
                >
                  {index}
                </span>
              ))}
              {indexes.length === 0 && <span className="no-entries">Нет записей после снимка</span>}
            </div>
            <p className="small">
              Зелёный: применено. Синий: подтверждено. Серый: только на диске. Показаны последние 12
              индексов, без содержимого записей.
            </p>
            <dl className="node-metrics">
              <div>
                <dt>Граница снимка</dt>
                <dd>{number(s.snapshotIndex)}</dd>
              </div>
              <div>
                <dt>Память процесса</dt>
                <dd>{bytes(process.rssBytes)}</dd>
              </div>
              <div>
                <dt>Записано в WAL</dt>
                <dd>{bytes(wal.writtenBytes)}</dd>
              </div>
              <div>
                <dt>Ожидают ответа</dt>
                <dd>{number(s.pendingClients)}</dd>
              </div>
              <div>
                <dt>Передано по RPC</dt>
                <dd>{bytes(s.rpcSentPayloadBytes)}</dd>
              </div>
            </dl>
          </>
        )}
        <small className="observed">
          Наблюдение: {new Date(node.observedAt).toLocaleTimeString('ru-RU')}
        </small>
      </details>
    </section>
  );
}
export function Steps({ state }: { state?: State }) {
  return (
    <section className="steps-section" id="experiment-results">
      <div className="section-title">
        <h2>Что произошло</h2>
        {state?.steps.length ? <span>{state.steps.length} результатов</span> : null}
      </div>
      {!state?.steps.length ? (
        <p className="empty-journal">Результаты появятся после запуска.</p>
      ) : (
        <ol className="steps">
          {state.steps.map((step, i) => {
            const copy = explainStep(step);
            return (
              <li key={`${i}-${step.id}`}>
                <span
                  className={step.passed ? 'check' : 'cross'}
                  aria-label={step.passed ? 'Проверка пройдена' : 'Проверка не пройдена'}
                >
                  {step.passed ? '✓' : '!'}
                </span>
                <details>
                  <summary>{copy.title}</summary>
                  <p>{copy.body}</p>
                  <pre>
                    {step.title}
                    {'\n'}
                    {step.detail}
                  </pre>
                </details>
              </li>
            );
          })}
        </ol>
      )}
    </section>
  );
}
export function History({ state }: { state?: State }) {
  return (
    <section className="history-section">
      <h3>Запросы клиента</h3>
      <p>
        Каждая строка — одна попытка чтения или записи. «Неизвестно» означает, что окончательный
        ответ не получен: операция могла выполниться. Номера вызова и ответа задают порядок событий,
        а не секунды.
      </p>
      <div className="table-scroll">
        <table>
          <thead>
            <tr>
              <th>ID</th>
              <th>Операция</th>
              <th>Вызов / ответ</th>
              <th>Результат</th>
              <th>Версия данных</th>
            </tr>
          </thead>
          <tbody>
            {state?.lab.history.map((item) => (
              <tr key={item.id}>
                <td>{item.id}</td>
                <td>
                  <strong>
                    {item.command.operation === 'PUT'
                      ? 'Запись'
                      : item.command.operation === 'GET'
                        ? 'Чтение'
                        : item.command.operation}
                  </strong>{' '}
                  <code>{item.command.key}</code>
                </td>
                <td>
                  {item.call} / {item.return ?? 'ответа нет'}
                </td>
                <td className={item.result ? '' : 'unknown'}>
                  {item.result?.code ?? 'Неизвестно (Unknown)'}
                </td>
                <td>{item.result?.revision ?? '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!state?.lab.history.length && <p className="muted">Запросов пока нет.</p>}
    </section>
  );
}
