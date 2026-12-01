import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { withLabel, type ScriptDocument, type ScriptStep } from './steps';
import { capturePut, doc, handlers, open, steps } from './testFixtures';

const ws = (action: string, extra: Partial<ScriptStep> = {}, data: Record<string, string> = {}): ScriptStep => ({
  type: 'websocket',
  ...extra,
  data: [
    { key: 'ws-action', value: action, type: 'websocket' },
    { key: 'ws-connection', value: 'ws1', type: 'websocket' },
    ...Object.entries(data).map(([key, value]) => ({ key, value, type: 'websocket' })),
  ],
});

const EXPECT: ScriptStep = ws(
  'expect',
  { uuid: 'w3', label: 'WebSocket expect [ws1] {"op":"joined","id":5} (disabled)', respFormat: 'json' },
  { 'ws-enabled': 'false' },
);

async function addStep(type: string) {
  await userEvent.click(screen.getByRole('button', { name: 'Add step' }));
  // the popup menu stays in its enter transition in jsdom, which hides it from role queries
  await userEvent.click(await screen.findByRole('menuitem', { name: type, hidden: true }));
  return screen.findByRole('dialog');
}

async function saved(bodies: ScriptDocument[]) {
  await userEvent.click(screen.getByRole('button', { name: 'Save' }));
  await waitFor(() => expect(bodies).toHaveLength(1));
  return bodies[0]!.steps ?? [];
}

const dataOf = (step: ScriptStep) => Object.fromEntries((step.data ?? []).map((d) => [d.key, d.value]));

describe('WebSocket step labels', () => {
  it('reads as the server labels them', () => {
    expect(withLabel(ws('connect', { protocol: 'wss', hostname: 'chat.test:8443', simplePath: '/socket' })).label).toBe(
      'WebSocket connect [ws1] wss://chat.test:8443/socket',
    );
    expect(withLabel(ws('send', { payload: '{"op":\n "join"}' })).label).toBe('WebSocket send [ws1] {"op": "join"}');
    expect(withLabel(ws('close')).label).toBe('WebSocket close [ws1]');
  });

  it('keeps the recorded message of an expect step, which the editor never loads', () => {
    expect(withLabel(EXPECT).label).toBe('WebSocket expect [ws1] {"op":"joined","id":5} (disabled)');
    const enabled = { ...EXPECT, data: EXPECT.data!.filter((d) => d.key !== 'ws-enabled') };
    expect(withLabel(enabled).label).toBe('WebSocket expect [ws1] {"op":"joined","id":5}');
  });
});

describe('WebSocket steps', () => {
  it('adds a connect step', async () => {
    const bodies: ScriptDocument[] = [];
    await open(handlers(doc(), { 'PUT /v2/scripts/7/steps': capturePut(bodies) }));

    const dialog = await addStep('WebSocket');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add' }));
    expect(within(dialog).getByText('Host is required')).toBeInTheDocument();

    await userEvent.type(within(dialog).getByLabelText('Host'), 'chat.test:8443');
    await userEvent.clear(within(dialog).getByLabelText('Path'));
    await userEvent.type(within(dialog).getByLabelText('Path'), '/socket');
    await userEvent.type(within(dialog).getByLabelText('Logging key'), 'ws connect');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add' }));

    expect(screen.getByText('WebSocket connect [ws1] wss://chat.test:8443/socket')).toBeInTheDocument();
    const added = (await saved(bodies)).at(-1)!;
    expect(added.type).toBe('websocket');
    expect(added).toMatchObject({ protocol: 'wss', hostname: 'chat.test:8443', simplePath: '/socket', loggingKey: 'ws connect' });
    expect(dataOf(added)).toEqual({ 'ws-action': 'connect', 'ws-connection': 'ws1' });
  });

  it('enables a recorded expect step and gives it a validation', async () => {
    const bodies: ScriptDocument[] = [];
    await open(handlers(doc({ steps: [...steps(), EXPECT] }), { 'PUT /v2/scripts/7/steps': capturePut(bodies) }));

    await userEvent.click(screen.getByRole('button', { name: /WebSocket expect \[ws1\]/ }));
    const dialog = await screen.findByRole('dialog');
    // the action of an existing step is fixed
    expect(within(dialog).getByLabelText('Enabled')).not.toBeChecked();
    await userEvent.click(within(dialog).getByLabelText('Enabled'));
    await userEvent.type(within(dialog).getByLabelText('Message contains'), 'joined');
    await userEvent.type(within(dialog).getByLabelText('Timeout'), '5000');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Done' }));

    expect(screen.getByText('WebSocket expect [ws1] {"op":"joined","id":5}')).toBeInTheDocument();
    const edited = (await saved(bodies)).find((s) => s.uuid === 'w3')!;
    expect(dataOf(edited)).toEqual({
      'ws-action': 'expect',
      'ws-connection': 'ws1',
      'ws-timeout': '5000',
      'ws-match': 'joined',
    });
    expect(edited.respFormat).toBe('json');
  });

  it('edits the message of a send step and checks a binary one is base64', async () => {
    const bodies: ScriptDocument[] = [];
    const send = withLabel(ws('send', { uuid: 'w2', payload: 'hello' }));
    await open(handlers(doc({ steps: [...steps(), send] }), { 'PUT /v2/scripts/7/steps': capturePut(bodies) }));

    await userEvent.click(screen.getByRole('button', { name: /WebSocket send \[ws1\] hello/ }));
    const dialog = await screen.findByRole('dialog');
    const message = within(dialog).getByLabelText('Message');
    await userEvent.clear(message);
    await userEvent.type(message, 'not base64!');
    await userEvent.click(within(dialog).getByLabelText('Binary message (base64)'));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Done' }));
    expect(within(dialog).getByText('A binary message has to be base64')).toBeInTheDocument();

    await userEvent.clear(message);
    await userEvent.type(message, 'AAEC');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Done' }));

    const edited = (await saved(bodies)).find((s) => s.uuid === 'w2')!;
    expect(edited.payload).toBe('AAEC');
    expect(dataOf(edited)['ws-binary']).toBe('true');
  });
});
