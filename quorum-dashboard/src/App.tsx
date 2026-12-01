import { useCallback, useEffect, useRef, useState } from 'react';
import { defaultApi } from './api';
import type { Action, LabApi, State } from './api';
import { message } from './format';
import { Experiment } from './Experiment';
import { ChaosPanel } from './ChaosPanel';
import { EvidencePanel } from './EvidencePanel';
import './styles.css';

const tabs = [
  ['live', 'Эксперимент'],
  ['chaos', 'Повтор событий'],
  ['evidence', 'Проверки проекта'],
] as const;

export function App({ api = defaultApi }: { api?: LabApi }) {
  const [state, setState] = useState<State>();
  const [pollError, setPollError] = useState('');
  const [actionError, setActionError] = useState('');
  const [sending, setSending] = useState(false);
  const sendingRef = useRef(false);
  const [tab, setTab] = useState<'live' | 'chaos' | 'evidence'>('live');
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    const poll = async () => {
      try {
        const next = await api.state();
        if (active) {
          setState(next);
          setPollError('');
        }
      } catch (error) {
        if (active) setPollError(message(error));
      } finally {
        if (active) {
          setNow(Date.now());
          timer = setTimeout(poll, 1000);
        }
      }
    };
    void poll();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [api]);
  const run = useCallback(
    async (action: Action) => {
      if (sendingRef.current || state?.busy || pollError) return;
      sendingRef.current = true;
      setSending(true);
      setActionError('');
      try {
        const response = await api.action(action);
        if (!response.accepted) throw new Error('Сервис занят; дождитесь текущего действия');
        setState(await api.state());
      } catch (error) {
        setActionError(message(error));
      } finally {
        sendingRef.current = false;
        setSending(false);
      }
    },
    [api, state?.busy, pollError],
  );
  const busy = sending || state?.busy === true;
  const errors = [pollError, actionError, state?.error, state?.lab.observerError]
    .filter(Boolean)
    .join(' · ');
  return (
    <div className="app-shell">
      <a className="skip-link" href="#main">
        Перейти к содержимому
      </a>
      <header className="masthead">
        <a className="brand" href="/" aria-label="QuorumLab, начало">
          <img src="/quorum.svg" alt="" />
          <span>QuorumLab</span>
        </a>
        <span className="brand-description">Как данные переживают сбои</span>
        <div className="environment">
          <span className={'signal ' + (pollError ? 'danger' : !state ? 'waiting' : '')} />
          {pollError
            ? 'Нет связи со стендом'
            : !state
              ? 'Подключаемся…'
              : 'Локальный стенд доступен'}
        </div>
      </header>
      <div className="workspace">
        <nav className="tabs" role="tablist" aria-label="Раздел лаборатории">
          {tabs.map(([id, label], position) => (
            <button
              key={id}
              id={`tab-${id}`}
              role="tab"
              aria-selected={tab === id}
              tabIndex={tab === id ? 0 : -1}
              aria-controls={`panel-${id}`}
              onClick={() => setTab(id)}
              onKeyDown={(event) => {
                const next =
                  event.key === 'ArrowRight'
                    ? (position + 1) % 3
                    : event.key === 'ArrowLeft'
                      ? (position + 2) % 3
                      : event.key === 'Home'
                        ? 0
                        : event.key === 'End'
                          ? 2
                          : -1;
                if (next < 0) return;
                event.preventDefault();
                setTab(tabs[next]![0]);
                document.getElementById(`tab-${tabs[next]![0]}`)?.focus();
              }}
            >
              {label}
            </button>
          ))}
        </nav>
        <main id="main">
          {errors && (
            <div className="error-banner" role="alert">
              <strong>{pollError ? 'Стенд перестал отвечать' : 'Действие требует внимания'}</strong>
              <p>
                {pollError
                  ? 'Проверьте, что терминал с сервисом остаётся открытым. Соединение проверяется автоматически; данные ниже могут быть устаревшими.'
                  : 'Полный результат пока не подтверждён. Подробности помогут найти причину.'}
              </p>
              <details>
                <summary>Подробности ошибки</summary>
                <pre>{errors}</pre>
              </details>
            </div>
          )}
          <div id={`panel-${tab}`} role="tabpanel" aria-labelledby={`tab-${tab}`}>
            {tab === 'live' && (
              <Experiment
                state={state}
                busy={busy}
                disconnected={!!pollError}
                now={now}
                run={run}
              />
            )}
            {tab === 'chaos' && (
              <ChaosPanel
                api={api}
                busy={!state || busy || !!pollError}
                run={run}
                generation={state?.generation ?? 0}
                phase={state?.phase ?? ''}
              />
            )}
            {tab === 'evidence' && <EvidencePanel api={api} />}
          </div>
        </main>
        <footer>
          <span>
            QuorumLab <span className="footer-version">v1</span>
          </span>
          <p>Raft и дисковый журнал на Java 21.</p>
          <a href="https://github.com/yergaliuly/QuorumLab" target="_blank" rel="noreferrer">
            Код и документация
          </a>
        </footer>
      </div>
    </div>
  );
}
