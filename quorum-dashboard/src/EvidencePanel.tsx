import { useEffect, useState } from 'react';
import { numeric, record } from './api';
import type { Evidence, LabApi, RecordValue } from './api';
import { message, shown } from './format';

export function EvidencePanel({ api }: { api: LabApi }) {
  const [data, setData] = useState<Evidence>();
  const [error, setError] = useState('');
  useEffect(() => {
    let current = true;
    void api.evidence().then(
      (value) => {
        if (current) setData(value);
      },
      (e) => {
        if (current) setError(message(e));
      },
    );
    return () => {
      current = false;
    };
  }, [api]);
  const scenarios = Array.isArray(data?.acceptance.scenarios)
    ? data.acceptance.scenarios.map(record)
    : [];
  const target = (
    Array.isArray(data?.benchmarks.results) ? data.benchmarks.results.map(record) : []
  ).find((item) => {
    const config = record(item.config);
    return (
      config.concurrency === 32 &&
      config.valueBytes === 1024 &&
      config.readPercent === 0 &&
      config.leaderFailure === false
    );
  });
  const measurements = record(target?.throughputAndLatency),
    rate = numeric(measurements.writesPerSecond),
    p95 = numeric(measurements.p95Nanos);
  return (
    <section className="evidence">
      <h1>На чём основаны результаты</h1>
      <p>
        Здесь собраны результаты тестов и измерений от 1 декабря 2026 года, сохранённые в релизе M8.
        Их можно изучить и сверить с исходными отчётами. Результаты текущего опыта находятся во
        вкладке «Эксперимент».
      </p>
      {error && (
        <div className="error-banner" role="alert">
          {error}
        </div>
      )}
      <div className="evidence-summary">
        <div>
          <strong>{shown(data?.benchmarks.executed)}</strong>
          <span>проверенных сочетаний нагрузки</span>
        </div>
        <div>
          <strong aria-label="Target throughput">
            {rate === undefined ? '—' : `${rate.toLocaleString('ru-RU')} / с`}
          </strong>
          <span>записей в секунду при 32 клиентах, значение 1 КБ</span>
        </div>
        <div>
          <strong aria-label="Target p95">
            {p95 === undefined ? '—' : `${Math.round(p95 / 1_000_000)} мс`}
          </strong>
          <span>время, в которое уложились 95% запросов в этом замере</span>
        </div>
      </div>
      <p className="measurement-note">
        Цели скорости пока не достигнуты: ориентиры — 100 записей в секунду и не более 200 мс для
        95% запросов. Числа выше относятся к одному измерению. Повторные замеры и разбор причин
        доступны в отчёте.
      </p>
      <div className="evidence-links">
        <a
          href="https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0"
          target="_blank"
          rel="noreferrer"
        >
          Скачать архив результатов
        </a>
        <a
          href="https://github.com/yergaliuly/QuorumLab/blob/main/docs/BENCHMARKS.md"
          target="_blank"
          rel="noreferrer"
        >
          Методика и ограничения
        </a>
        <a
          href="https://github.com/yergaliuly/QuorumLab/blob/main/docs/ACCEPTANCE.md"
          target="_blank"
          rel="noreferrer"
        >
          Все требования и проверки
        </a>
      </div>
      <details>
        <summary>Какие сценарии проверены ({scenarios.length})</summary>
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Сценарий</th>
                <th>Метод теста</th>
                <th>Источник результата</th>
              </tr>
            </thead>
            <tbody>
              {scenarios.map((item, i) => (
                <tr key={i}>
                  <td>{shown(item.scenario)}</td>
                  <td>{shown(item.sourceMethod)}</td>
                  <td>
                    {shown(item.snapshot)} / {shown(item.task)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
      <EvidenceJson title="Окружение измерений: исходные данные" value={data?.hardware} />
      <EvidenceJson title="Все измерения: исходный JSON" value={data?.benchmarks} />
    </section>
  );
}
function EvidenceJson({ title, value }: { title: string; value?: RecordValue }) {
  return (
    <details>
      <summary>{title}</summary>
      <pre>{JSON.stringify(value, null, 2)}</pre>
    </details>
  );
}
