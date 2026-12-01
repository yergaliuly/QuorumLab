import type { Action, State } from './api';
import { NodePanel, Steps, History } from './LivePanels';
import { demoStages, getDemoOutcome } from './experimentModel';
import { ServerIcon } from './ServerIcon';

const commands: { action: Action; label: string; hint: string }[] = [
  {
    action: 'START',
    label: 'Запустить 3 узла',
    hint: 'Создать кластер и дождаться выборов лидера.',
  },
  {
    action: 'PUT',
    label: 'Записать 100',
    hint: 'Сохранить account/A = 100 с подтверждением большинства.',
  },
  {
    action: 'GET',
    label: 'Прочитать значение',
    hint: 'Получить подтверждённое значение account/A.',
  },
  {
    action: 'KILL_LEADER',
    label: 'Остановить лидера',
    hint: 'Аварийно остановить процесс и дождаться новых выборов.',
  },
  {
    action: 'ISOLATE_LEADER',
    label: 'Изолировать лидера',
    hint: 'Разорвать его связи с соседями, попробовать записать 200 и прочитать значение.',
  },
  {
    action: 'HEAL',
    label: 'Восстановить сеть',
    hint: 'Вернуть связи и повторить незавершённую запись с тем же ID.',
  },
  {
    action: 'RESTART_ALL',
    label: 'Перезапустить все узлы',
    hint: 'Остановить процессы, сохранив диск, затем проверить чтение.',
  },
  {
    action: 'CHECK',
    label: 'Проверить историю',
    hint: 'Проверить ответы независимой программой Porcupine.',
  },
];

export function Experiment({
  state,
  busy,
  disconnected,
  now,
  run,
}: {
  state?: State;
  busy: boolean;
  disconnected: boolean;
  now: number;
  run: (action: Action) => Promise<void>;
}) {
  const outcome = getDemoOutcome(state);
  const firstFailure = state?.steps.findIndex((step) => !step.passed) ?? -1;
  const count =
    state?.action === 'DEMO'
      ? Math.min(firstFailure < 0 ? state.steps.length : firstFailure, 15)
      : 0;
  const stage = demoStages.find((s) => count < s.end) ?? demoStages[4];
  const live = state?.lab.live === true;
  const verdict = state?.lab.checker.verdict;
  const replay = state?.lab.replay.detail;
  return (
    <>
      <section className="experiment-intro">
        <div>
          <h1>Переживёт ли запись отказ сервера?</h1>
          <p>Запишем число, отключим серверы и проверим, сохранились ли данные.</p>
        </div>
        <div className="launch">
          {outcome === 'passed' ? (
            <a className="primary result-link" href="#experiment-results">
              Разобрать результаты
            </a>
          ) : live && !busy ? (
            <a
              className="primary result-link"
              href="#manual-controls"
              onClick={() => {
                const panel = document.getElementById('manual-controls');
                if (panel instanceof HTMLDetailsElement) panel.open = true;
              }}
            >
              Выбрать действие
            </a>
          ) : (
            <button
              className="primary"
              disabled={!state || busy || live || disconnected}
              onClick={() => void run('DEMO')}
            >
              {busy && state?.action === 'DEMO'
                ? 'Эксперимент выполняется…'
                : 'Запустить эксперимент'}
            </button>
          )}
          {!live && <p>Автоматически, около минуты.</p>}
        </div>
      </section>
      <section className="experiment-bench" aria-label="Три сервера и сохранённая запись">
        <div className="topology">
          <div className="section-title">
            <h2>Кластер</h2>
            <span>Большинство — 2 из 3</span>
          </div>
          <div className="nodes">
            {state?.lab.nodes.length
              ? state.lab.nodes.map((node) => (
                  <NodePanel key={node.id} node={node} now={now} disconnected={disconnected} />
                ))
              : [1, 2, 3].map((id) => (
                  <section className="node waiting" key={id}>
                    <ServerIcon />
                    <h3>Сервер {id}</h3>
                    <p>{!state || disconnected ? 'Нет наблюдения' : 'Ещё не запущен'}</p>
                  </section>
                ))}
          </div>
          <p className="topology-caption">Для подтверждения записи нужны два сервера из трёх.</p>
        </div>
        <aside className="record-panel">
          <span className="record-label">Последнее подтверждённое чтение</span>
          <code>account/A</code>
          <output aria-label="Последнее подтверждённое значение">
            {state?.lab.lastValue || '—'}
          </output>
          <div className="verification-line">
            <span className={verdict === 'Ok' ? 'check' : 'muted'}>
              {verdict === 'Ok' ? '✓' : '○'}
            </span>
            <div>
              <strong>
                {verdict === 'Ok'
                  ? 'История согласована'
                  : verdict === 'Unknown'
                    ? 'Проверка не дала ответа'
                    : !verdict || verdict === 'NOT_RUN'
                      ? 'История не проверена'
                      : 'История не прошла проверку'}
              </strong>
              <small>
                Porcupine:{' '}
                <output aria-label="Вердикт истории">
                  {verdict ? String(verdict) : 'не запускался'}
                </output>
              </small>
            </div>
          </div>
          {verdict === 'Unknown' && <p className="small">Успех пока не подтверждён.</p>}
          <div className="verification-line">
            <span className={replay === 'MATCH / PASS' ? 'check' : 'muted'}>
              {replay === 'MATCH / PASS' ? '✓' : '○'}
            </span>
            <div>
              <strong>
                {replay === 'MATCH / PASS' ? 'События совпали' : 'Повтор не проверен'}
              </strong>
              <small>
                <output aria-label="Вердикт replay">
                  {replay ? String(replay) : 'не запускался'}
                </output>
              </small>
            </div>
          </div>
        </aside>
      </section>
      {(!live || state?.action === 'DEMO') && (
        <section className="journey" aria-label="Ход эксперимента">
          <div className="section-title">
            <h2>Что проверяем</h2>
            <span>{state?.action === 'DEMO' ? `${count} из 15 проверок завершено` : ''}</span>
          </div>
          <ol className="journey-stages">
            {demoStages.map((s, index) => (
              <li
                key={s.title}
                className={
                  count >= s.end
                    ? 'complete'
                    : outcome === 'running' && stage === s
                      ? 'current'
                      : ''
                }
                aria-current={outcome === 'running' && stage === s ? 'step' : undefined}
              >
                <span>{count >= s.end ? '✓' : index + 1}</span>
                <strong>{s.title}</strong>
              </li>
            ))}
          </ol>
          {outcome !== 'pending' && (
            <div className={'guide-message ' + outcome} role="status">
              <strong>
                {outcome === 'passed'
                  ? 'Эксперимент пройден'
                  : outcome === 'failed'
                    ? 'Эксперимент остановился на проверке'
                    : outcome === 'incomplete'
                      ? 'Проверка результата не завершена'
                      : outcome === 'running'
                        ? stage.title
                        : 'Начните с автоматического эксперимента'}
              </strong>
              <p>
                {outcome === 'passed'
                  ? 'После сбоев прочитали 200. История и повтор событий прошли проверку.'
                  : outcome === 'failed' || outcome === 'incomplete'
                    ? 'Результат не подтверждён. Подробности — в шагах ниже.'
                    : outcome === 'running'
                      ? stage.hint
                      : live
                        ? 'Для этого стенда доступны отдельные команды ниже. Полный эксперимент выполняется один раз на свежем стенде.'
                        : 'Нажмите «Запустить эксперимент». Можно просто наблюдать: сервис сам выполнит действия, а здесь появятся результаты.'}
              </p>
            </div>
          )}
        </section>
      )}
      <div className="explore-sections">
        <details className="manual-controls" id="manual-controls">
          <summary>Управлять вручную</summary>
          <p>
            Каждая кнопка выполняет одно действие на этих трёх серверах. Сначала запустите узлы;
            пока действие выполняется, остальные команды недоступны.
          </p>
          {disconnected && (
            <p className="caution">
              Нет связи со стендом. Команды станут доступны после восстановления соединения.
            </p>
          )}
          <div className="action-list">
            {commands.map((command) => (
              <div key={command.action}>
                <button
                  aria-label={command.label}
                  disabled={
                    !state || busy || disconnected || (command.action === 'START' ? live : !live)
                  }
                  onClick={() => void run(command.action)}
                >
                  {command.label}
                </button>
                <p>{command.hint}</p>
              </div>
            ))}
          </div>
        </details>
        <details className="concepts">
          <summary>Как это устроено</summary>
          <p>
            Наблюдения за серверами обновляются по очереди примерно раз в секунду. Последнее чтение
            показывает полученный ранее ответ; для актуального значения нажмите «Прочитать
            значение».
          </p>
          <dl>
            <div>
              <dt>Raft</dt>
              <dd>Правила, по которым серверы выбирают лидера и согласуют порядок операций.</dd>
            </div>
            <div>
              <dt>Кворум</dt>
              <dd>
                Большинство голосов. При трёх серверах нужны два: один оставшийся сервер не может
                сам подтвердить новую запись.
              </dd>
            </div>
            <div>
              <dt>Журнал и WAL</dt>
              <dd>
                Операции сохраняются на диск по порядку. После перезапуска сервер восстанавливает
                подтверждённые данные из журнала.
              </dd>
            </div>
            <div>
              <dt>Неизвестный исход</dt>
              <dd>
                Клиент не получил окончательный ответ. Операция могла выполниться; повтор использует
                тот же ID, чтобы её распознать.
              </dd>
            </div>
            <div>
              <dt>Проверка истории</dt>
              <dd>
                Porcupine ищет допустимый последовательный порядок операций с учётом их ответов и
                времени вызова.
              </dd>
            </div>
          </dl>
        </details>
      </div>
      {!!state?.steps.length && <Steps state={state} />}
      <details className="technical-history">
        <summary>История запросов и ответов</summary>
        <History state={state} />
      </details>
    </>
  );
}
