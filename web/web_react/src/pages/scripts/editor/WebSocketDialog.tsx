import { Button } from 'primereact/button';
import { Checkbox } from 'primereact/checkbox';
import { Dialog } from 'primereact/dialog';
import { Dropdown } from 'primereact/dropdown';
import { InputText } from 'primereact/inputtext';
import { InputTextarea } from 'primereact/inputtextarea';
import { Message } from 'primereact/message';
import { TabPanel, TabView } from 'primereact/tabview';
import { useRef, useState, type FormEvent } from 'react';
import { Field } from '../../../components/Field';
import { focusOnShow } from '../../../components/focusOnShow';
import { KeyValueTable } from '../../../components/KeyValueTable';
import { useConfigOptions } from '../../../hooks/useConfigOptions';
import { AssignmentsEditor, ResponseFormat, rulesProblem, ValidationsEditor } from './ResponseRulesEditor';
import { encodeOnFail, encodeRules, parseOnFail, parseRules, type Assignment, type Validation } from './responseRules';
import {
  dataValue,
  ENTRY_TYPES,
  isTimeValue,
  KEYS,
  newWebSocketStep,
  withLabel,
  withWsData,
  WS_ACTIONS,
  WS_DEFAULT_CONNECTION,
  WS_PROTOCOLS,
  wsAction,
  wsEnabled,
  type ScriptStep,
  type WsAction,
} from './steps';

const TIMEOUT_HELP = 'Milliseconds; 30000 when empty';

/**
 * Adds or edits a WebSocket step: one action (connect, send, expect or close) on a named connection.
 * A recorded session is a connect step, a step per message, and a close step; the messages the server
 * sent are imported as expect steps that are switched off until enabled here.
 */
export function WebSocketDialog({
  groups,
  step,
  readOnly,
  onHide,
  onSave,
}: {
  /** The script's group names, for "go to group" */
  groups: string[];
  /** The step to edit; a new one is added when absent */
  step?: ScriptStep;
  readOnly: boolean;
  onHide: () => void;
  onSave: (step: ScriptStep) => void;
}) {
  const [draft, setDraft] = useState<ScriptStep>(() => structuredClone(step ?? newWebSocketStep('connect')));
  const [action, setAction] = useState<WsAction>(() => (step && wsAction(step)) || 'connect');
  const [connection, setConnection] = useState(() => dataValue(draft, KEYS.wsConnection) ?? WS_DEFAULT_CONNECTION);
  const [timeout, setTimeoutValue] = useState(() => dataValue(draft, KEYS.wsTimeout) ?? '');
  const [match, setMatch] = useState(() => dataValue(draft, KEYS.wsMatch) ?? '');
  const [binary, setBinary] = useState(() => dataValue(draft, KEYS.wsBinary) === 'true');
  const [enabled, setEnabled] = useState(() => wsEnabled(draft));
  const [closeCode, setCloseCode] = useState(() => dataValue(draft, KEYS.wsCloseCode) ?? '');
  const [rules, setRules] = useState(() => parseRules(draft.responseData));
  const [onFail, setOnFail] = useState(() => parseOnFail(draft.onFail));
  const [error, setError] = useState<string>();
  const options = useConfigOptions();
  const first = useRef<HTMLInputElement>(null);
  const failureTypes = options.data?.stepOptions?.['failureTypes'] ?? [{ label: 'Abort script, goto next script', value: 'abort' }];

  const clear = <T,>(setter: (value: T) => void) => (value: T) => {
    setError(undefined);
    setter(value);
  };
  const set = (change: Partial<ScriptStep>) => {
    setError(undefined);
    setDraft((d) => ({ ...d, ...change }));
  };
  const setValidations = (validations: Validation[]) => {
    setError(undefined);
    setRules((r) => ({ ...r, validations }));
  };
  const setAssignments = (assignments: Assignment[]) => {
    setError(undefined);
    setRules((r) => ({ ...r, assignments }));
  };

  const problem = (): string | undefined => {
    if (!connection.trim()) return 'Connection name is required';
    if (timeout.trim() && !isTimeValue(timeout)) return 'Timeout has to be a whole number of milliseconds, a variable, a function or an expression';
    if (onFail.action === 'goto' && !onFail.group.trim()) return 'Choose the group to go to on failure';
    if (action === 'connect' && !draft.hostname?.trim()) return 'Host is required';
    if (action === 'send' && !draft.payload) return 'Message is required';
    if (action === 'send' && binary && !/^[A-Za-z0-9+/=\s]+$/.test(draft.payload ?? '') && !/[@#]/.test(draft.payload ?? '')) {
      return 'A binary message has to be base64';
    }
    if (action === 'close' && closeCode.trim() && !/^\d{4}$/.test(closeCode.trim()) && !isTimeValue(closeCode)) {
      return 'Close code has to be a four-digit status code such as 1000';
    }
    if (action === 'expect') {
      if ([...rules.validations, ...rules.assignments].some((r) => r.location !== 'Body')) {
        return 'A WebSocket message has only a body: use the Body location';
      }
      return rulesProblem(rules.validations, rules.assignments);
    }
    return undefined;
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const found = problem();
    if (found) {
      setError(found);
      return;
    }
    const connect = action === 'connect';
    const expect = action === 'expect';
    onSave(
      withLabel({
        ...draft,
        type: 'websocket',
        onFail: encodeOnFail(onFail.action, onFail.group),
        // only what the action uses is kept
        protocol: connect ? (draft.protocol ?? 'wss') : undefined,
        hostname: connect ? draft.hostname!.trim() : undefined,
        simplePath: connect ? draft.simplePath?.trim() || '/' : undefined,
        requestheaders: connect ? (draft.requestheaders ?? []).filter((e) => e.key?.trim()) : [],
        queryStrings: connect ? (draft.queryStrings ?? []).filter((e) => e.key?.trim()) : [],
        payload: action === 'send' ? draft.payload : undefined,
        respFormat: expect ? draft.respFormat : undefined,
        responseData: expect ? encodeRules(rules.validations, rules.assignments) : [],
        data: withWsData(draft, {
          [KEYS.wsAction]: action,
          [KEYS.wsConnection]: connection.trim(),
          [KEYS.wsTimeout]: connect || expect ? timeout.trim() : undefined,
          [KEYS.wsBinary]: action === 'send' && binary ? 'true' : undefined,
          [KEYS.wsMatch]: expect ? match : undefined,
          [KEYS.wsEnabled]: expect && !enabled ? 'false' : undefined,
          [KEYS.wsCloseCode]: action === 'close' ? closeCode.trim() : undefined,
        }),
      }),
    );
  };

  return (
    <Dialog
      header={step ? (readOnly ? 'WebSocket step' : 'Edit WebSocket step') : 'Add WebSocket step'}
      visible
      onHide={onHide}
      className="request-dialog"
      modal
      draggable={false}
      onShow={focusOnShow(first)}
    >
      <form onSubmit={submit}>
        <div className="form-columns request-general">
          <Field label="Action" htmlFor="ws-action">
            <Dropdown
              inputId="ws-action"
              value={action}
              options={[...WS_ACTIONS]}
              optionLabel="label"
              optionValue="value"
              onChange={(e) => clear(setAction)(e.value as WsAction)}
              // a recorded step keeps what it is; add a new step for a different action
              disabled={readOnly || !!step}
            />
          </Field>
          <Field label="Connection" htmlFor="ws-connection" help="Steps with the same name act on the same socket">
            <InputText id="ws-connection" ref={first} value={connection} onChange={(e) => clear(setConnection)(e.target.value)} disabled={readOnly} />
          </Field>
          <Field label="Name" htmlFor="ws-name">
            <InputText id="ws-name" value={draft.name ?? ''} onChange={(e) => set({ name: e.target.value })} disabled={readOnly} />
          </Field>
          <Field label="Group" htmlFor="ws-group" help="Steps with the same group name form a group the on-failure actions can skip or jump to">
            <InputText id="ws-group" value={draft.scriptGroupName ?? ''} onChange={(e) => set({ scriptGroupName: e.target.value })} disabled={readOnly} />
          </Field>
          {action === 'connect' && (
            <>
              <Field label="Protocol" htmlFor="ws-protocol">
                <Dropdown inputId="ws-protocol" value={draft.protocol ?? 'wss'} options={WS_PROTOCOLS} onChange={(e) => set({ protocol: e.value as string })} disabled={readOnly} />
              </Field>
              <Field label="Host" htmlFor="ws-host" help="With the port if it isn't the default, e.g. chat.example.com:8443">
                <InputText id="ws-host" value={draft.hostname ?? ''} onChange={(e) => set({ hostname: e.target.value })} disabled={readOnly} />
              </Field>
              <Field label="Path" htmlFor="ws-path">
                <InputText id="ws-path" value={draft.simplePath ?? ''} onChange={(e) => set({ simplePath: e.target.value })} placeholder="/" disabled={readOnly} />
              </Field>
            </>
          )}
          {(action === 'connect' || action === 'expect') && (
            <Field label="Timeout" htmlFor="ws-timeout" help={`${action === 'connect' ? 'How long to wait for the handshake' : 'How long to wait for the message'}. ${TIMEOUT_HELP}`}>
              <InputText id="ws-timeout" value={timeout} onChange={(e) => clear(setTimeoutValue)(e.target.value)} placeholder="30000" disabled={readOnly} />
            </Field>
          )}
          {action === 'expect' && (
            <>
              <Field label="Enabled" htmlFor="ws-enabled" help="A disabled expect step stays in the script but isn't run. Recorded server messages start disabled.">
                <Checkbox inputId="ws-enabled" checked={enabled} onChange={(e) => clear(setEnabled)(!!e.checked)} disabled={readOnly} />
              </Field>
              <Field label="Message contains" htmlFor="ws-match" help="Waits for the next message containing this text; other messages stay queued for later steps. Empty takes the next message.">
                <InputText id="ws-match" value={match} onChange={(e) => clear(setMatch)(e.target.value)} disabled={readOnly} />
              </Field>
            </>
          )}
          {action === 'close' && (
            <Field label="Close code" htmlFor="ws-close-code" help="1000 (normal closure) when empty">
              <InputText id="ws-close-code" value={closeCode} onChange={(e) => clear(setCloseCode)(e.target.value)} placeholder="1000" disabled={readOnly} />
            </Field>
          )}
          <Field label="On failure" htmlFor="ws-onfail" help="What a user does when the step fails">
            <Dropdown
              inputId="ws-onfail"
              value={onFail.action}
              options={failureTypes}
              optionLabel="label"
              optionValue="value"
              onChange={(e) => clear(setOnFail)({ ...onFail, action: e.value as string })}
              disabled={readOnly}
            />
          </Field>
          {onFail.action === 'goto' && (
            <Field label="Go to group" htmlFor="ws-goto">
              <Dropdown
                inputId="ws-goto"
                value={onFail.group || null}
                options={[...new Set([...groups, ...(onFail.group ? [onFail.group] : [])])]}
                onChange={(e) => clear(setOnFail)({ ...onFail, group: (e.value as string) ?? '' })}
                editable
                placeholder="Group name"
                disabled={readOnly}
              />
            </Field>
          )}
          <Field label="Logging key" htmlFor="ws-logging" help="Reports this step's timing in the results">
            <InputText id="ws-logging" value={draft.loggingKey ?? ''} onChange={(e) => set({ loggingKey: e.target.value })} disabled={readOnly} />
          </Field>
        </div>

        {action === 'connect' && (
          <TabView className="request-tabs">
            <TabPanel header={`Headers (${draft.requestheaders?.length ?? 0})`}>
              <KeyValueTable
                entries={draft.requestheaders ?? []}
                onChange={(requestheaders) => set({ requestheaders })}
                newType={ENTRY_TYPES.header}
                keyLabel="Header"
                valueLabel="Value"
                addLabel="Add header"
                readOnly={readOnly}
                emptyMessage="No handshake headers."
              />
            </TabPanel>
            <TabPanel header={`Query string (${draft.queryStrings?.length ?? 0})`}>
              <KeyValueTable
                entries={draft.queryStrings ?? []}
                onChange={(queryStrings) => set({ queryStrings })}
                newType={ENTRY_TYPES.queryString}
                keyLabel="Parameter"
                valueLabel="Value"
                addLabel="Add parameter"
                readOnly={readOnly}
                emptyMessage="No query string parameters."
              />
            </TabPanel>
          </TabView>
        )}
        {action === 'send' && (
          <>
            <div className="tab-toolbar">
              <Checkbox inputId="ws-binary" checked={binary} onChange={(e) => clear(setBinary)(!!e.checked)} disabled={readOnly} />
              <label htmlFor="ws-binary">Binary message (base64)</label>
            </div>
            <InputTextarea
              value={draft.payload ?? ''}
              onChange={(e) => set({ payload: e.target.value })}
              rows={10}
              className="payload"
              aria-label="Message"
              readOnly={readOnly}
              spellCheck={false}
            />
          </>
        )}
        {action === 'expect' && (
          <TabView className="request-tabs">
            <TabPanel header={`Validations (${rules.validations.length})`}>
              <ResponseFormat value={draft.respFormat} onChange={(respFormat) => set({ respFormat })} readOnly={readOnly} />
              <ValidationsEditor rules={rules.validations} onChange={setValidations} readOnly={readOnly} />
            </TabPanel>
            <TabPanel header={`Assignments (${rules.assignments.length})`}>
              <ResponseFormat value={draft.respFormat} onChange={(respFormat) => set({ respFormat })} readOnly={readOnly} />
              <AssignmentsEditor rules={rules.assignments} onChange={setAssignments} readOnly={readOnly} />
            </TabPanel>
          </TabView>
        )}

        {error && <Message severity="error" text={error} className="editor-message" />}
        <div className="form-actions">
          <Button type="button" label={readOnly ? 'Close' : 'Cancel'} text onClick={onHide} />
          {!readOnly && <Button type="submit" label={step ? 'Done' : 'Add'} />}
        </div>
      </form>
    </Dialog>
  );
}
