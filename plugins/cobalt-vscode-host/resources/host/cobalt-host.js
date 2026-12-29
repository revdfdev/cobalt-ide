// Cobalt VS Code Extension Host shim (Bun / Node)
// Communicates with Cobalt IDE over newline-delimited JSON-RPC on stdio.
const Module = require('module');
const fs = require('fs');
const path = require('path');
const readline = require('readline');

const extDir = process.env.COBALT_EXT_DIR;
const extMain = process.env.COBALT_EXT_MAIN;
const workspaceRoot = process.env.COBALT_WORKSPACE_ROOT || process.cwd();
const webviewBaseUrl = process.env.COBALT_WEBVIEW_BASE_URL || '';

const webviewProviders = new Map();
const commandHandlers = new Map();
const messageListeners = new Set();
const secretCache = new Map();
const secretRequests = new Map();
let nextSecretRequest = 1;

// Stdout carries only the protocol. All other output of an extension goes to stderr.
const writeProtocol = process.stdout.write.bind(process.stdout);
process.stdout.write = process.stderr.write.bind(process.stderr);
console.log = console.info = console.debug = (...args) => console.error(...args);

function send(msg) {
  writeProtocol(JSON.stringify(msg) + '\n');
}

function log(level, text) {
  send({ type: 'log', level, text: String(text) });
}

class EventEmitter {
  constructor() { this._listeners = []; }
  get event() {
    return (fn) => {
      this._listeners.push(fn);
      return { dispose: () => { this._listeners = this._listeners.filter((x) => x !== fn); } };
    };
  }
  fire(data) {
    for (const fn of this._listeners) {
      try { fn(data); } catch (err) { log('error', err.stack || err.message); }
    }
  }
  dispose() { this._listeners = []; }
}

class Disposable {
  constructor(fn) { this._fn = fn; }
  dispose() { if (typeof this._fn === 'function') this._fn(); }
}

class CancellationTokenSource {
  constructor() {
    this._emitter = new EventEmitter();
    this.token = { isCancellationRequested: false, onCancellationRequested: this._emitter.event };
  }
  cancel() { this.token.isCancellationRequested = true; this._emitter.fire(); }
  dispose() { this._emitter.dispose(); }
}

class Position { constructor(line, character) { this.line = line; this.character = character; } }
class Range { constructor(start, end) { this.start = start; this.end = end; } }
class Selection extends Range { constructor(anchor, active) { super(anchor, active); this.anchor = anchor; this.active = active; } }
class ThemeColor { constructor(id) { this.id = id; } }

function toWebviewUrl(uri) {
  if (!webviewBaseUrl || !extDir) return uri;
  const fsPath = uri && (uri.fsPath || String(uri));
  if (!fsPath) return uri;
  const rel = path.relative(extDir, fsPath).replace(/\\/g, '/');
  if (rel.startsWith('..')) return uri;
  const url = `${webviewBaseUrl}/${rel.split('/').map(encodeURIComponent).join('/')}`;
  return { scheme: 'http', path: rel, fsPath, toString: () => url };
}

const vscode = {
  EventEmitter,
  Disposable,
  CancellationTokenSource,
  Position,
  Range,
  Selection,
  ThemeColor,
  ConfigurationTarget: { Global: 1, Workspace: 2, WorkspaceFolder: 3 },
  StatusBarAlignment: { Left: 1, Right: 2 },
  ProgressLocation: { SourceControl: 1, Window: 10, Notification: 15 },
  extensions: {
    all: [],
    getExtension: () => undefined,
  },
  Uri: {
    file: (fsPath) => ({ scheme: 'file', fsPath, path: fsPath, toString: () => `file://${fsPath}` }),
    parse: (s) => ({ scheme: s.split(':')[0] || 'file', fsPath: s.replace(/^file:\/\//, ''), path: s, toString: () => s }),
    joinPath: (base, ...parts) => {
      const joined = path.join(base.fsPath || String(base), ...parts);
      return { scheme: 'file', fsPath: joined, path: joined, toString: () => `file://${joined}` };
    },
  },
  commands: {
    registerCommand: (id, fn) => {
      commandHandlers.set(id, fn);
      send({ type: 'registerCommand', id });
      return { dispose: () => commandHandlers.delete(id) };
    },
    executeCommand: async (id, ...args) => {
      if (commandHandlers.has(id)) return await commandHandlers.get(id)(...args);
      send({ type: 'executeCommand', id, args });
      return undefined;
    },
  },
  window: {
    // The host has no dialogs yet. `undefined` means that the user made no choice, so an extension never gets a confirmation by default.
    showInformationMessage: (msg) => { send({ type: 'notify', level: 'info', text: String(msg) }); return Promise.resolve(undefined); },
    showWarningMessage: (msg) => { send({ type: 'notify', level: 'warn', text: String(msg) }); return Promise.resolve(undefined); },
    showErrorMessage: (msg) => { send({ type: 'notify', level: 'error', text: String(msg) }); return Promise.resolve(undefined); },
    createOutputChannel: (name) => ({
      name,
      append: (s) => log('info', `[${name}] ${s}`),
      appendLine: (s) => log('info', `[${name}] ${s}`),
      clear: () => {},
      show: () => {},
      dispose: () => {},
    }),
    createTerminal: (opts) => {
      const name = typeof opts === 'string' ? opts : (opts && opts.name) || 'Cobalt Terminal';
      return {
        name,
        show: () => {},
        sendText: (text) => send({ type: 'terminalSendText', name, text }),
        dispose: () => {},
      };
    },
    registerWebviewViewProvider: (viewId, provider) => {
      webviewProviders.set(viewId, provider);
      send({ type: 'registerWebviewView', viewId });
      const emitter = new EventEmitter();
      const webview = {
        options: {},
        html: '',
        asWebviewUri: toWebviewUrl,
        cspSource: "'self' 'unsafe-inline' 'unsafe-eval' data: blob: http://127.0.0.1:*",
        onDidReceiveMessage: emitter.event,
        postMessage: (message) => { send({ type: 'webviewPostMessage', viewId, message }); return Promise.resolve(true); },
      };
      let currentHtml = '';
      Object.defineProperty(webview, 'html', {
        get: () => currentHtml,
        set: (val) => {
          currentHtml = String(val || '');
          send({ type: 'webviewHtml', viewId, html: currentHtml });
        },
      });
      const webviewView = {
        viewType: viewId,
        webview,
        visible: true,
        onDidDispose: new EventEmitter().event,
        onDidChangeVisibility: new EventEmitter().event,
        show: () => {},
      };
      messageListeners.add((msg) => {
        if (msg.type === 'webviewMessage' && msg.viewId === viewId) emitter.fire(msg.message);
      });
      try { provider.resolveWebviewView(webviewView, {}, { isCancellationRequested: false, onCancellationRequested: () => ({ dispose: () => {} }) }); }
      catch (err) { log('error', `resolveWebviewView(${viewId}) failed: ${err.stack || err.message}`); }
      return { dispose: () => webviewProviders.delete(viewId) };
    },
    showQuickPick: async () => undefined,
    showInputBox: async () => undefined,
    withProgress: async (_opts, task) => task({ report: () => {} }, { isCancellationRequested: false, onCancellationRequested: () => ({ dispose: () => {} }) }),
    tabGroups: { all: [], activeTabGroup: { tabs: [] }, onDidChangeTabGroups: () => ({ dispose: () => {} }), onDidChangeTabs: () => ({ dispose: () => {} }) },
    onDidChangeActiveTextEditor: () => ({ dispose: () => {} }),
    activeTextEditor: undefined,
  },
  workspace: {
    workspaceFolders: [{ uri: { scheme: 'file', fsPath: workspaceRoot, path: workspaceRoot, toString: () => `file://${workspaceRoot}` }, name: path.basename(workspaceRoot), index: 0 }],
    getConfiguration: () => ({
      get: (_k, def) => def,
      has: () => false,
      update: () => Promise.resolve(),
    }),
    findFiles: async () => [],
    getWorkspaceFolder: () => ({ uri: vscode.Uri.file(workspaceRoot), name: path.basename(workspaceRoot), index: 0 }),
    openTextDocument: async (uriOrPath) => {
      const p = typeof uriOrPath === 'string' ? uriOrPath : (uriOrPath && uriOrPath.fsPath) || '';
      const text = p && fs.existsSync(p) ? await fs.promises.readFile(p, 'utf8') : '';
      return { uri: vscode.Uri.file(p), fileName: p, getText: () => text, lineCount: text.split('\n').length };
    },
    applyEdit: async () => true,
    onDidChangeConfiguration: () => ({ dispose: () => {} }),
    fs: {
      readFile: async (uri) => fs.promises.readFile(uri.fsPath || String(uri)),
      writeFile: async (uri, content) => fs.promises.writeFile(uri.fsPath || String(uri), content),
      stat: async (uri) => fs.promises.stat(uri.fsPath || String(uri)),
    },
  },
  env: {
    appName: 'Cobalt',
    uriScheme: 'cobalt',
    language: 'en',
    machineId: 'cobalt-local',
    openExternal: (uri) => { send({ type: 'openExternal', url: String(uri) }); return Promise.resolve(true); },
    clipboard: {
      readText: () => Promise.resolve(''),
      writeText: (text) => { send({ type: 'clipboardWrite', text: String(text) }); return Promise.resolve(); },
    },
  },
  version: '1.96.0',
};

const origLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (request === 'vscode') return vscode;
  return origLoad.apply(this, arguments);
};

const rl = readline.createInterface({ input: process.stdin });
rl.on('line', (line) => {
  try {
    const msg = JSON.parse(line);
    if (msg.type === 'executeCommand' && commandHandlers.has(msg.id)) {
      Promise.resolve(commandHandlers.get(msg.id)(...(msg.args || []))).catch((err) => log('error', err.stack || err.message));
    }
    if (msg.type === 'secretValue') {
      const resolve = secretRequests.get(msg.id);
      secretRequests.delete(msg.id);
      if (resolve) resolve(msg.value);
    }
    for (const listener of messageListeners) listener(msg);
  } catch (err) {
    log('error', `Invalid host RPC line: ${err.message}`);
  }
});

const context = {
  subscriptions: [],
  extensionPath: extDir,
  extensionUri: vscode.Uri.file(extDir),
  globalStorageUri: vscode.Uri.file(path.join(extDir, '.storage')),
  secrets: {
    get: (k) => {
      if (secretCache.has(k)) return Promise.resolve(secretCache.get(k));
      return new Promise((resolve) => {
        const id = nextSecretRequest++;
        secretRequests.set(id, resolve);
        send({ type: 'secretGet', id, key: k });
      });
    },
    store: (k, v) => { secretCache.set(k, v); send({ type: 'secretStore', key: k, value: v }); return Promise.resolve(); },
    delete: (k) => { secretCache.set(k, undefined); send({ type: 'secretDelete', key: k }); return Promise.resolve(); },
    onDidChange: new EventEmitter().event,
  },
  globalState: { get: (_k, d) => d, update: () => Promise.resolve(), keys: () => [] },
  workspaceState: { get: (_k, d) => d, update: () => Promise.resolve(), keys: () => [] },
};

if (!extDir || !extMain) {
  log('warn', 'No extension entrypoint specified (COBALT_EXT_MAIN empty).');
  send({ type: 'ready' });
} else {
  const entry = path.resolve(extDir, extMain);
  send({ type: 'ready', entry });
  try {
    const ext = require(entry);
    if (ext && typeof ext.activate === 'function') {
      Promise.resolve(ext.activate(context)).then(
        () => log('info', `Activated ${entry}`),
        (err) => log('error', `activate() rejected: ${err.stack || err.message}`),
      );
    }
  } catch (err) {
    log('error', `Failed to load ${entry}: ${err.stack || err.message}`);
  }
}
