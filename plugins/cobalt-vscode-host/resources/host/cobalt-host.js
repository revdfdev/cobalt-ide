// Cobalt VS Code Extension Host shim (Bun / Node)
// Communicates with Cobalt IDE over newline-delimited JSON-RPC on stdio.
const Module = require('module');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const readline = require('readline');

const extDir = process.env.COBALT_EXT_DIR;
const extMain = process.env.COBALT_EXT_MAIN;
const workspaceRoot = process.env.COBALT_WORKSPACE_ROOT || process.cwd();
const webviewBaseUrl = process.env.COBALT_WEBVIEW_BASE_URL || '';

const commandHandlers = new Map();
const webviewMessageHandlers = new Map();
const secretCache = new Map();
const secretRequests = new Map();
let nextSecretRequest = 1;
const openQuestions = new Map();
let nextQuestion = 1;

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

function describeError(err) {
  return (err && (err.stack || err.message)) || String(err);
}

const loggedOnce = new Set();
function logOnce(level, text) {
  if (loggedOnce.has(text)) return;
  loggedOnce.add(text);
  log(level, text);
}

// One failed promise of an extension must not stop the host and its webviews.
process.on('unhandledRejection', (err) => log('error', `Unhandled rejection: ${describeError(err)}`));
process.on('uncaughtException', (err) => log('error', `Uncaught exception: ${describeError(err)}`));

function readJson(file, fallback) {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return fallback;
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// Value types
// ---------------------------------------------------------------------------------------------------------------------

class Disposable {
  constructor(fn) { this._fn = fn; }
  static from(...items) { return new Disposable(() => items.forEach((item) => item && item.dispose())); }
  dispose() {
    const fn = this._fn;
    this._fn = undefined;
    if (typeof fn === 'function') fn();
  }
}

class EventEmitter {
  constructor() {
    this._listeners = new Set();
    this.event = (fn, thisArg, disposables) => {
      const listener = thisArg ? fn.bind(thisArg) : fn;
      this._listeners.add(listener);
      const disposable = new Disposable(() => this._listeners.delete(listener));
      if (Array.isArray(disposables)) disposables.push(disposable);
      return disposable;
    };
  }
  fire(data) {
    for (const fn of [...this._listeners]) {
      try { fn(data); } catch (err) { log('error', describeError(err)); }
    }
  }
  dispose() { this._listeners.clear(); }
}

/** An event that the IDE does not send yet. */
const silentEvent = () => new EventEmitter().event;

class CancellationTokenSource {
  constructor() {
    this._emitter = new EventEmitter();
    this.token = { isCancellationRequested: false, onCancellationRequested: this._emitter.event };
  }
  cancel() {
    if (this.token.isCancellationRequested) return;
    this.token.isCancellationRequested = true;
    this._emitter.fire();
  }
  dispose() { this._emitter.dispose(); }
}

class CancellationError extends Error {
  constructor() { super('Canceled'); this.name = 'Canceled'; }
}

class Position {
  constructor(line, character) { this.line = line; this.character = character; }
  compareTo(other) { return this.line - other.line || this.character - other.character; }
  isBefore(other) { return this.compareTo(other) < 0; }
  isBeforeOrEqual(other) { return this.compareTo(other) <= 0; }
  isAfter(other) { return this.compareTo(other) > 0; }
  isAfterOrEqual(other) { return this.compareTo(other) >= 0; }
  isEqual(other) { return this.compareTo(other) === 0; }
  translate(lineOrChange = 0, characterDelta = 0) {
    const change = typeof lineOrChange === 'object' ? lineOrChange : { lineDelta: lineOrChange, characterDelta };
    return new Position(this.line + (change.lineDelta || 0), this.character + (change.characterDelta || 0));
  }
  with(lineOrChange = this.line, character = this.character) {
    if (typeof lineOrChange !== 'object') return new Position(lineOrChange, character);
    const { line = this.line, character: column = this.character } = lineOrChange;
    return new Position(line, column);
  }
}

class Range {
  constructor(a, b, c, d) {
    const [first, second] = typeof a === 'number' ? [new Position(a, b), new Position(c, d)] : [a, b];
    const inOrder = first.line < second.line || (first.line === second.line && first.character <= second.character);
    this.start = inOrder ? first : second;
    this.end = inOrder ? second : first;
  }
  get isEmpty() { return this.start.isEqual(this.end); }
  get isSingleLine() { return this.start.line === this.end.line; }
  contains(other) {
    if (other instanceof Range) return this.contains(other.start) && this.contains(other.end);
    return this.start.isBeforeOrEqual(other) && this.end.isAfterOrEqual(other);
  }
  isEqual(other) { return this.start.isEqual(other.start) && this.end.isEqual(other.end); }
  intersection(other) {
    const start = this.start.isAfter(other.start) ? this.start : other.start;
    const end = this.end.isBefore(other.end) ? this.end : other.end;
    return start.isAfter(end) ? undefined : new Range(start, end);
  }
  union(other) {
    return new Range(this.start.isBefore(other.start) ? this.start : other.start, this.end.isAfter(other.end) ? this.end : other.end);
  }
  with(startOrChange = this.start, end = this.end) {
    if (startOrChange instanceof Position) return new Range(startOrChange, end);
    return new Range(startOrChange.start || this.start, startOrChange.end || this.end);
  }
}

class Selection extends Range {
  constructor(a, b, c, d) {
    super(a, b, c, d);
    [this.anchor, this.active] = typeof a === 'number' ? [new Position(a, b), new Position(c, d)] : [a, b];
  }
  get isReversed() { return this.anchor.isAfter(this.active); }
}

const URI_PARTS = /^(?:([^:/?#]+):)?(?:\/\/([^/?#]*))?([^?#]*)(?:\?([^#]*))?(?:#(.*))?$/s;

function decodePart(text) {
  try { return decodeURIComponent(text); } catch { return text; }
}

class Uri {
  constructor(scheme, authority, uriPath, query, fragment, external) {
    this.scheme = scheme || 'file';
    this.authority = authority || '';
    this.path = uriPath || '';
    this.query = query || '';
    this.fragment = fragment || '';
    // The text that `parse` got. Decoding and encoding again changes an escaped `&` in the query of a sign-in address.
    Object.defineProperty(this, '_external', { value: external });
  }
  static file(fsPath) {
    const normalized = process.platform === 'win32' ? fsPath.replace(/\\/g, '/') : fsPath;
    return new Uri('file', '', normalized.startsWith('/') ? normalized : `/${normalized}`);
  }
  static parse(value) {
    const text = String(value);
    const [, scheme, authority, uriPath, query, fragment] = URI_PARTS.exec(text);
    return new Uri(scheme, decodePart(authority || ''), decodePart(uriPath), decodePart(query || ''), decodePart(fragment || ''), scheme && text);
  }
  static from({ scheme, authority, path: uriPath, query, fragment }) { return new Uri(scheme, authority, uriPath, query, fragment); }
  static joinPath(base, ...parts) { return base.with({ path: path.posix.join(base.path || '/', ...parts) }); }
  static isUri(value) { return value instanceof Uri; }
  static revive(data) { return data instanceof Uri || !data ? data : Uri.from(data); }
  get fsPath() {
    if (this.authority && this.scheme === 'file') return `//${this.authority}${this.path}`;
    return process.platform === 'win32' ? this.path.replace(/^\/([A-Za-z]:)/, '$1').replace(/\//g, '\\') : this.path;
  }
  with(change) {
    const { scheme = this.scheme, authority = this.authority, path: uriPath = this.path, query = this.query, fragment = this.fragment } = change;
    return new Uri(scheme, authority, uriPath, query, fragment);
  }
  toString(skipEncoding) {
    if (this._external && !skipEncoding) return this._external;
    const encode = skipEncoding ? (text) => text : (text) => encodeURI(text).replace(/[?#]/g, encodeURIComponent);
    const prefix = this.authority || this.scheme === 'file' ? `${this.scheme}://${this.authority}` : `${this.scheme}:`;
    return prefix + encode(this.path) + (this.query && `?${encode(this.query)}`) + (this.fragment && `#${encode(this.fragment)}`);
  }
  toJSON() {
    const { scheme, authority, path: uriPath, query, fragment, fsPath } = this;
    return { $mid: 1, scheme, authority, path: uriPath, query, fragment, fsPath };
  }
}

class FileSystemError extends Error {
  constructor(messageOrUri, code = 'Unknown') {
    super(messageOrUri === undefined ? code : String(messageOrUri));
    this.name = 'FileSystemError';
    this.code = code;
  }
  static FileNotFound(target) { return new FileSystemError(target, 'FileNotFound'); }
  static FileExists(target) { return new FileSystemError(target, 'FileExists'); }
  static FileNotADirectory(target) { return new FileSystemError(target, 'FileNotADirectory'); }
  static FileIsADirectory(target) { return new FileSystemError(target, 'FileIsADirectory'); }
  static NoPermissions(target) { return new FileSystemError(target, 'NoPermissions'); }
  static Unavailable(target) { return new FileSystemError(target, 'Unavailable'); }
}

class MarkdownString {
  constructor(value = '', supportThemeIcons = false) {
    this.value = value;
    this.supportThemeIcons = supportThemeIcons;
  }
  appendText(text) { this.value += String(text).replace(/[\\`*_{}[\]()#+\-!~]/g, '\\$&'); return this; }
  appendMarkdown(text) { this.value += text; return this; }
  appendCodeblock(code, language = '') { this.value += `\n\`\`\`${language}\n${code}\n\`\`\`\n`; return this; }
}

class TextEdit {
  constructor(range, newText) { this.range = range; this.newText = newText; }
  static replace(range, text) { return new TextEdit(range, text); }
  static insert(position, text) { return new TextEdit(new Range(position, position), text); }
  static delete(range) { return new TextEdit(range, ''); }
}

class WorkspaceEdit {
  constructor() { this._edits = new Map(); this._fileOperations = []; }
  get size() { return this._edits.size + this._fileOperations.length; }
  _add(uri, edit) { this.set(uri, [...this.get(uri), edit]); }
  get(uri) { const entry = this._edits.get(String(uri)); return entry ? entry[1] : []; }
  set(uri, edits) { this._edits.set(String(uri), [uri, edits || []]); }
  has(uri) { return this._edits.has(String(uri)); }
  entries() { return [...this._edits.values()]; }
  replace(uri, range, text) { this._add(uri, TextEdit.replace(range, text)); }
  insert(uri, position, text) { this._add(uri, TextEdit.insert(position, text)); }
  delete(uri, range) { this._add(uri, TextEdit.delete(range)); }
  createFile(uri, options) { this._fileOperations.push({ kind: 'create', uri, options }); }
  deleteFile(uri, options) { this._fileOperations.push({ kind: 'delete', uri, options }); }
  renameFile(uri, newUri, options) { this._fileOperations.push({ kind: 'rename', uri, newUri, options }); }
}

/** Makes a class that only keeps its constructor arguments in the named fields. */
function record(name, ...fields) {
  return { [name]: class { constructor(...args) { fields.forEach((field, i) => { this[field] = args[i]; }); } } }[name];
}

/** Makes an enum with a reverse mapping, as the TypeScript compiler does. */
function enumOf(first, ...names) {
  const result = {};
  names.forEach((name, i) => { result[name] = first + i; result[first + i] = name; });
  return result;
}

const ThemeIcon = record('ThemeIcon', 'id', 'color');
ThemeIcon.File = new ThemeIcon('file');
ThemeIcon.Folder = new ThemeIcon('folder');

const CodeActionKind = class CodeActionKind {
  constructor(value) { this.value = value; }
  append(part) { return new CodeActionKind(this.value ? `${this.value}.${part}` : part); }
  contains(other) { return other.value === this.value || other.value.startsWith(`${this.value}.`); }
};
CodeActionKind.Empty = new CodeActionKind('');
CodeActionKind.QuickFix = new CodeActionKind('quickfix');
CodeActionKind.Refactor = new CodeActionKind('refactor');
CodeActionKind.Source = new CodeActionKind('source');

const types = {
  Disposable, EventEmitter, CancellationTokenSource, CancellationError, Position, Range, Selection, Uri, FileSystemError, MarkdownString,
  TextEdit, WorkspaceEdit, ThemeIcon, CodeActionKind,
  ThemeColor: record('ThemeColor', 'id'),
  RelativePattern: record('RelativePattern', 'baseUri', 'pattern'),
  Location: record('Location', 'uri', 'range'),
  Diagnostic: record('Diagnostic', 'range', 'message', 'severity'),
  Hover: record('Hover', 'contents', 'range'),
  CodeLens: record('CodeLens', 'range', 'command'),
  CodeAction: record('CodeAction', 'title', 'kind'),
  CompletionItem: record('CompletionItem', 'label', 'kind'),
  CompletionList: record('CompletionList', 'items', 'isIncomplete'),
  InlineCompletionItem: record('InlineCompletionItem', 'insertText', 'range', 'command'),
  SnippetString: record('SnippetString', 'value'),
  TreeItem: record('TreeItem', 'label', 'collapsibleState'),
  FileDecoration: record('FileDecoration', 'badge', 'tooltip', 'color'),
  NotebookRange: record('NotebookRange', 'start', 'end'),
  NotebookCellData: record('NotebookCellData', 'kind', 'value', 'languageId'),
  NotebookData: record('NotebookData', 'cells'),
  NotebookEdit: Object.assign(record('NotebookEdit', 'range', 'newCells'), {
    insertCells(index, cells) { return new types.NotebookEdit(new types.NotebookRange(index, index), cells); },
    replaceCells(range, cells) { return new types.NotebookEdit(range, cells); },
    deleteCells(range) { return new types.NotebookEdit(range, []); },
  }),
  NotebookCellOutput: record('NotebookCellOutput', 'items', 'metadata'),
  NotebookCellOutputItem: Object.assign(record('NotebookCellOutputItem', 'data', 'mime'), {
    text(value, mime = 'text/plain') { return new types.NotebookCellOutputItem(Buffer.from(value), mime); },
    error(err) { return new types.NotebookCellOutputItem(Buffer.from(describeError(err)), 'application/vnd.code.notebook.error'); },
  }),
  TabInputText: record('TabInputText', 'uri'),
  TabInputTextDiff: record('TabInputTextDiff', 'original', 'modified'),
  TabInputCustom: record('TabInputCustom', 'uri', 'viewType'),
  TabInputWebview: record('TabInputWebview', 'viewType'),
  TabInputNotebook: record('TabInputNotebook', 'uri', 'notebookType'),
  TabInputNotebookDiff: record('TabInputNotebookDiff', 'original', 'modified', 'notebookType'),
  TabInputTerminal: record('TabInputTerminal'),
};

const enums = {
  CodeActionTriggerKind: enumOf(1, 'Invoke', 'Automatic'),
  ColorThemeKind: enumOf(1, 'Light', 'Dark', 'HighContrast', 'HighContrastLight'),
  CommentMode: enumOf(0, 'Editing', 'Preview'),
  CommentThreadCollapsibleState: enumOf(0, 'Collapsed', 'Expanded'),
  CommentThreadFocus: enumOf(1, 'Reply', 'Comment'),
  CommentThreadState: enumOf(0, 'Unresolved', 'Resolved'),
  CompletionItemKind: enumOf(0, 'Text', 'Method', 'Function', 'Constructor', 'Field', 'Variable', 'Class', 'Interface', 'Module', 'Property',
    'Unit', 'Value', 'Enum', 'Keyword', 'Snippet', 'Color', 'File', 'Reference', 'Folder', 'EnumMember', 'Constant', 'Struct', 'Event',
    'Operator', 'TypeParameter', 'User', 'Issue'),
  ConfigurationTarget: enumOf(1, 'Global', 'Workspace', 'WorkspaceFolder'),
  DecorationRangeBehavior: enumOf(0, 'OpenOpen', 'ClosedClosed', 'OpenClosed', 'ClosedOpen'),
  DiagnosticSeverity: enumOf(0, 'Error', 'Warning', 'Information', 'Hint'),
  EndOfLine: enumOf(1, 'LF', 'CRLF'),
  ExtensionKind: enumOf(1, 'UI', 'Workspace'),
  ExtensionMode: enumOf(1, 'Production', 'Development', 'Test'),
  FileChangeType: enumOf(1, 'Changed', 'Created', 'Deleted'),
  FilePermission: enumOf(1, 'Readonly'),
  FileType: { Unknown: 0, File: 1, Directory: 2, SymbolicLink: 64 },
  InlineCompletionTriggerKind: enumOf(0, 'Invoke', 'Automatic'),
  LogLevel: enumOf(0, 'Off', 'Trace', 'Debug', 'Info', 'Warning', 'Error'),
  NotebookCellKind: enumOf(1, 'Markup', 'Code'),
  NotebookEditorRevealType: enumOf(0, 'Default', 'InCenter', 'InCenterIfOutsideViewport', 'AtTop'),
  OverviewRulerLane: { Left: 1, Center: 2, Right: 4, Full: 7 },
  ProgressLocation: { SourceControl: 1, Window: 10, Notification: 15 },
  QuickPickItemKind: { Separator: -1, Default: 0 },
  StatusBarAlignment: enumOf(1, 'Left', 'Right'),
  SymbolKind: enumOf(0, 'File', 'Module', 'Namespace', 'Package', 'Class', 'Method', 'Property', 'Field', 'Constructor', 'Enum', 'Interface',
    'Function', 'Variable', 'Constant', 'String', 'Number', 'Boolean', 'Array', 'Object', 'Key', 'Null', 'EnumMember', 'Struct', 'Event',
    'Operator', 'TypeParameter'),
  TextDocumentChangeReason: enumOf(1, 'Undo', 'Redo'),
  TextDocumentSaveReason: enumOf(1, 'Manual', 'AfterDelay', 'FocusOut'),
  TextEditorRevealType: enumOf(0, 'Default', 'InCenter', 'InCenterIfOutsideViewport', 'AtTop'),
  TextEditorSelectionChangeKind: enumOf(1, 'Keyboard', 'Mouse', 'Command'),
  TreeItemCollapsibleState: enumOf(0, 'None', 'Collapsed', 'Expanded'),
  UIKind: enumOf(1, 'Desktop', 'Web'),
  ViewColumn: { Active: -1, Beside: -2, One: 1, Two: 2, Three: 3 },
};

// ---------------------------------------------------------------------------------------------------------------------
// Storage and settings. They stay outside the extension folder, because an update replaces that folder.
// ---------------------------------------------------------------------------------------------------------------------

const packageJson = (extDir && readJson(path.join(extDir, 'package.json'), undefined)) || {};
const storageDir = extDir ? path.resolve(extDir, '..', '..', 'vscode-storage', path.basename(extDir)) : path.join(workspaceRoot, '.cobalt');
const workspaceId = crypto.createHash('sha256').update(workspaceRoot).digest('hex').slice(0, 16);
const workspaceStorageDir = path.join(storageDir, 'workspaces', workspaceId);

function writeJson(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temporary = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(temporary, JSON.stringify(data), { mode: 0o600 });
  fs.renameSync(temporary, file);
}

function createMemento(file) {
  const data = readJson(file, {});
  return {
    get: (key, fallback) => (Object.hasOwn(data, key) ? data[key] : fallback),
    keys: () => Object.keys(data),
    update: async (key, value) => {
      if (value === undefined) delete data[key]; else data[key] = value;
      writeJson(file, data);
    },
    setKeysForSync: () => {},
  };
}

function defaultSettings() {
  const sections = [(packageJson.contributes || {}).configuration || []].flat();
  const defaults = {};
  for (const section of sections) {
    for (const [key, schema] of Object.entries(section.properties || {})) {
      if (schema.default !== undefined) defaults[key] = schema.default;
    }
  }
  return defaults;
}

const settingDefaults = defaultSettings();
const settingsFile = path.join(storageDir, 'settings.json');
const userSettings = readJson(settingsFile, {});
const configurationChanged = new EventEmitter();

function readSetting(key) {
  if (Object.hasOwn(userSettings, key)) return userSettings[key];
  if (Object.hasOwn(settingDefaults, key)) return settingDefaults[key];
  const section = {};
  for (const fullKey of Object.keys({ ...settingDefaults, ...userSettings })) {
    if (!fullKey.startsWith(`${key}.`)) continue;
    const names = fullKey.slice(key.length + 1).split('.');
    const last = names.pop();
    let target = section;
    for (const name of names) {
      if (typeof target[name] !== 'object' || target[name] === null) target[name] = {};
      target = target[name];
    }
    target[last] = readSetting(fullKey);
  }
  return Object.keys(section).length > 0 ? section : undefined;
}

function getConfiguration(section) {
  const fullKey = (key) => (section ? `${section}.${key}` : key);
  const values = (section && readSetting(section)) || {};
  return {
    ...(typeof values === 'object' ? values : {}),
    get: (key, fallback) => {
      const value = readSetting(fullKey(key));
      return value === undefined ? fallback : value;
    },
    has: (key) => readSetting(fullKey(key)) !== undefined,
    inspect: (key) => ({ key: fullKey(key), defaultValue: settingDefaults[fullKey(key)], globalValue: userSettings[fullKey(key)] }),
    update: async (key, value) => {
      const changed = fullKey(key);
      if (value === undefined) delete userSettings[changed]; else userSettings[changed] = value;
      writeJson(settingsFile, userSettings);
      configurationChanged.fire({
        affectsConfiguration: (name) => changed === name || changed.startsWith(`${name}.`) || name.startsWith(`${changed}.`),
      });
    },
  };
}

// ---------------------------------------------------------------------------------------------------------------------
// Webviews
// ---------------------------------------------------------------------------------------------------------------------

function toWebviewUrl(uri) {
  if (!webviewBaseUrl || !extDir || !uri) return uri;
  const fsPath = uri.fsPath || String(uri);
  const rel = path.relative(extDir, fsPath).replace(/\\/g, '/');
  if (rel.startsWith('..') || path.isAbsolute(rel)) return uri;
  return Uri.parse(`${webviewBaseUrl}/${rel.split('/').map(encodeURIComponent).join('/')}`);
}

function createWebview(viewId, title) {
  const received = new EventEmitter();
  webviewMessageHandlers.set(viewId, (message) => received.fire(message));
  let html = '';
  return {
    options: {},
    get html() { return html; },
    set html(value) {
      html = String(value || '');
      send({ type: 'webviewHtml', viewId, title: title(), html });
    },
    asWebviewUri: toWebviewUrl,
    cspSource: "'self' 'unsafe-inline' 'unsafe-eval' data: blob: http://127.0.0.1:*",
    onDidReceiveMessage: received.event,
    postMessage: (message) => { send({ type: 'webviewPostMessage', viewId, message }); return Promise.resolve(true); },
  };
}

const contextKeys = new Map();
const contributedViews = new Map(
  Object.values((packageJson.contributes || {}).views || {}).flat().map((view) => [view.id, view]),
);
const pendingViews = new Map();

/** Supports the operators `!`, `&&`, `||`, `==` and `!=`. Another expression counts as true, so the view stays reachable. */
function matchesWhen(when) {
  if (!when) return true;
  return when.split('||').some((alternative) => alternative.split('&&').every((raw) => {
    const term = /^\s*(!?)\s*([\w.:-]+)\s*(?:(==|!=)\s*'?([^']*?)'?)?\s*$/.exec(raw);
    if (!term) return true;
    const [, not, key, operator, expected] = term;
    const value = contextKeys.get(key);
    const result = operator ? (String(value) === expected) === (operator === '==') : Boolean(value);
    return not ? !result : result;
  }));
}

/** VS Code resolves a view only if its `when` clause is true. */
function resolvePendingViews() {
  for (const [viewId, provider] of [...pendingViews]) {
    const contributed = contributedViews.get(viewId) || {};
    if (!matchesWhen(contributed.when)) continue;
    pendingViews.delete(viewId);
    const view = {
      viewType: viewId,
      title: contributed.name || viewId,
      description: undefined,
      badge: undefined,
      visible: true,
      onDidDispose: silentEvent(),
      onDidChangeVisibility: silentEvent(),
      show: () => send({ type: 'webviewShow', viewId }),
    };
    view.webview = createWebview(viewId, () => view.title);
    Promise.resolve()
      .then(() => provider.resolveWebviewView(view, { state: undefined }, new CancellationTokenSource().token))
      .catch((err) => log('error', `resolveWebviewView(${viewId}) failed: ${describeError(err)}`));
  }
}

let nextPanel = 1;
function createWebviewPanel(viewType, title, showOptions, options) {
  const viewId = `${viewType}#${nextPanel++}`;
  const disposed = new EventEmitter();
  let isDisposed = false;
  const panel = {
    viewType, title, options: options || {}, active: true, visible: true, iconPath: undefined,
    viewColumn: typeof showOptions === 'object' ? showOptions.viewColumn : showOptions,
    onDidDispose: disposed.event,
    onDidChangeViewState: silentEvent(),
    reveal: () => send({ type: 'webviewShow', viewId }),
    dispose: () => {
      if (isDisposed) return;
      isDisposed = true;
      webviewMessageHandlers.delete(viewId);
      send({ type: 'webviewDispose', viewId });
      disposed.fire();
    },
  };
  panel.webview = createWebview(viewId, () => panel.title);
  return panel;
}

// ---------------------------------------------------------------------------------------------------------------------
// Files and documents
// ---------------------------------------------------------------------------------------------------------------------

const ERROR_CODES = {
  ENOENT: 'FileNotFound', EEXIST: 'FileExists', ENOTDIR: 'FileNotADirectory', EISDIR: 'FileIsADirectory', EACCES: 'NoPermissions', EPERM: 'NoPermissions',
};

async function onDisk(uri, action) {
  if (uri.scheme !== 'file') throw FileSystemError.Unavailable(uri);
  try {
    return await action(uri.fsPath);
  } catch (err) {
    throw new FileSystemError(`${uri}: ${err.message}`, ERROR_CODES[err.code]);
  }
}

function fileType(entry) {
  if (entry.isSymbolicLink()) return enums.FileType.SymbolicLink;
  if (entry.isDirectory()) return enums.FileType.Directory;
  return entry.isFile() ? enums.FileType.File : enums.FileType.Unknown;
}

const fileSystem = {
  readFile: (uri) => onDisk(uri, (file) => fs.promises.readFile(file)),
  writeFile: (uri, content) => onDisk(uri, async (file) => {
    await fs.promises.mkdir(path.dirname(file), { recursive: true });
    await fs.promises.writeFile(file, content);
  }),
  stat: (uri) => onDisk(uri, async (file) => {
    const stat = await fs.promises.stat(file);
    return { type: fileType(stat), size: stat.size, ctime: stat.ctimeMs, mtime: stat.mtimeMs };
  }),
  readDirectory: (uri) => onDisk(uri, async (file) =>
    (await fs.promises.readdir(file, { withFileTypes: true })).map((entry) => [entry.name, fileType(entry)])),
  createDirectory: (uri) => onDisk(uri, async (file) => { await fs.promises.mkdir(file, { recursive: true }); }),
  delete: (uri, options = {}) => onDisk(uri, (file) => fs.promises.rm(file, { recursive: Boolean(options.recursive) })),
  rename: (source, target, options = {}) => onDisk(source, async (file) => {
    if (!options.overwrite && fs.existsSync(target.fsPath)) throw Object.assign(new Error('The target exists'), { code: 'EEXIST' });
    await fs.promises.rename(file, target.fsPath);
  }),
  copy: (source, target, options = {}) => onDisk(source, (file) =>
    fs.promises.cp(file, target.fsPath, { recursive: true, force: Boolean(options.overwrite), errorOnExist: !options.overwrite })),
  isWritableFileSystem: (scheme) => scheme === 'file',
};

function createDocument(uri, text, languageId = 'plaintext') {
  const starts = [0];
  for (let i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) starts.push(i + 1);
  const lineText = (line) => text.slice(starts[line], starts[line + 1]).replace(/\r?\n$/, '');
  const clampLine = (line) => Math.min(Math.max(line, 0), starts.length - 1);
  const offsetAt = (position) => {
    const line = clampLine(position.line);
    return starts[line] + Math.min(Math.max(position.character, 0), lineText(line).length);
  };
  return {
    uri, languageId, fileName: uri.fsPath, isUntitled: uri.scheme === 'untitled', isDirty: false, isClosed: false, version: 1,
    eol: text.includes('\r\n') ? enums.EndOfLine.CRLF : enums.EndOfLine.LF,
    lineCount: starts.length,
    getText: (range) => (range ? text.slice(offsetAt(range.start), offsetAt(range.end)) : text),
    offsetAt,
    positionAt: (offset) => {
      let line = starts.length - 1;
      while (starts[line] > offset) line--;
      return new Position(line, Math.max(offset, 0) - starts[line]);
    },
    lineAt: (lineOrPosition) => {
      const line = typeof lineOrPosition === 'number' ? lineOrPosition : lineOrPosition.line;
      if (line < 0 || line >= starts.length) throw new Error('Illegal value for `line`');
      const content = lineText(line);
      const range = new Range(line, 0, line, content.length);
      const indent = content.search(/\S/);
      return {
        lineNumber: line, text: content, range, rangeIncludingLineBreak: range,
        firstNonWhitespaceCharacterIndex: indent < 0 ? content.length : indent, isEmptyOrWhitespace: indent < 0,
      };
    },
    validateRange: (range) => range,
    validatePosition: (position) => position,
    getWordRangeAtPosition: () => undefined,
    save: async () => false,
  };
}

const contentProviders = new Map();

async function openTextDocument(target) {
  if (target === undefined || (typeof target === 'object' && !(target instanceof Uri))) {
    return createDocument(Uri.from({ scheme: 'untitled', path: 'Untitled-1' }), (target && target.content) || '', target && target.language);
  }
  const uri = typeof target === 'string' ? Uri.file(target) : target;
  const provider = contentProviders.get(uri.scheme);
  if (provider) return createDocument(uri, (await provider.provideTextDocumentContent(uri, new CancellationTokenSource().token)) || '');
  return createDocument(uri, Buffer.from(await fileSystem.readFile(uri)).toString('utf8'));
}

// ---------------------------------------------------------------------------------------------------------------------
// The `vscode` module
// ---------------------------------------------------------------------------------------------------------------------

/** Logs each missing member once and returns `undefined`, so an extension can still test whether the function exists. */
function namespace(name, members) {
  return new Proxy(members, {
    get(target, key) {
      if (!(key in target) && typeof key === 'string' && key !== 'then' && key !== 'toJSON') {
        logOnce('warn', `The host does not support vscode.${name}.${key}`);
      }
      return target[key];
    },
  });
}

/** For a feature that the IDE does not show yet. The registration succeeds, and the provider gets no calls. */
const registerNothing = () => new Disposable();

function events(...names) {
  return Object.fromEntries(names.map((name) => [name, silentEvent()]));
}

/** The result is the item that the user chose. It is `undefined` if the user closed the message, so no choice is ever assumed. */
function notify(level) {
  return (text, ...rest) => {
    const isOptions = rest[0] && typeof rest[0] === 'object' && !Array.isArray(rest[0]) && rest[0].title === undefined;
    const options = isOptions ? rest[0] : {};
    const items = (isOptions ? rest.slice(1) : rest).flat().filter((item) => item !== undefined && item !== null);
    const message = { type: 'notify', level, text: String(text) };
    if (options.modal) {
      message.modal = true;
      if (options.detail) message.detail = String(options.detail);
    }
    else if (items.length === 0) {
      send(message);
      return Promise.resolve(undefined);
    }
    const closeItem = items.find((item) => item.isCloseAffordance);
    message.id = nextQuestion++;
    message.items = items.map((item) => String(typeof item === 'object' ? item.title : item));
    message.hasCloseItem = closeItem !== undefined;
    return new Promise((resolve) => {
      openQuestions.set(message.id, (index) => resolve(items[index] ?? (options.modal ? closeItem : undefined)));
      send(message);
    });
  };
}

function createOutputChannel(name, options) {
  const write = (level) => (value, ...args) => log(level, `[${name}] ${[value, ...args].map((x) => (x instanceof Error ? describeError(x) : String(x))).join(' ')}`);
  return {
    name,
    logLevel: enums.LogLevel.Info,
    onDidChangeLogLevel: silentEvent(),
    append: write('info'), appendLine: write('info'), replace: write('info'),
    trace: () => {}, debug: () => {}, info: write('info'), warn: write('warn'), error: write('error'),
    clear: () => {}, show: () => {}, hide: () => {}, dispose: () => {},
    ...(typeof options === 'string' ? { languageId: options } : {}),
  };
}

function createTerminal(nameOrOptions, shellPath, shellArgs) {
  const options = typeof nameOrOptions === 'object' ? nameOrOptions : { name: nameOrOptions, shellPath, shellArgs };
  const name = options.name || 'Cobalt Terminal';
  return {
    name,
    creationOptions: options,
    exitStatus: undefined,
    state: { isInteractedWith: false },
    shellIntegration: undefined,
    processId: Promise.resolve(undefined),
    show: () => {}, hide: () => {}, dispose: () => {},
    sendText: (text) => send({ type: 'terminalSendText', name, text }),
  };
}

function createStatusBarItem(idOrAlignment, alignmentOrPriority, priority) {
  const hasId = typeof idOrAlignment === 'string';
  return {
    id: hasId ? idOrAlignment : packageJson.name,
    alignment: (hasId ? alignmentOrPriority : idOrAlignment) || enums.StatusBarAlignment.Left,
    priority: hasId ? priority : alignmentOrPriority,
    name: undefined, text: '', tooltip: undefined, color: undefined, backgroundColor: undefined, command: undefined,
    show: () => {}, hide: () => {}, dispose: () => {},
  };
}

function createCommentController(id, label) {
  return {
    id, label, options: undefined, commentingRangeProvider: undefined, reactionHandler: undefined,
    createCommentThread: (uri, range, comments) => ({
      uri, range, comments, canReply: true, collapsibleState: enums.CommentThreadCollapsibleState.Collapsed, dispose: () => {},
    }),
    dispose: () => {},
  };
}

const extension = {
  id: extDir ? path.basename(extDir) : '',
  extensionUri: Uri.file(extDir || workspaceRoot),
  extensionPath: extDir,
  extensionKind: enums.ExtensionKind.Workspace,
  packageJSON: packageJson,
  isActive: false,
  exports: undefined,
  activate: () => Promise.resolve(extension.exports),
};

const workspaceFolders = [{ uri: Uri.file(workspaceRoot), name: path.basename(workspaceRoot), index: 0 }];

function getWorkspaceFolder(uri) {
  if (!uri || uri.scheme !== 'file') return undefined;
  return workspaceFolders.find((folder) => {
    const rel = path.relative(folder.uri.fsPath, uri.fsPath);
    return rel !== '..' && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel);
  });
}

async function executeCommand(id, ...args) {
  if (commandHandlers.has(id)) return commandHandlers.get(id)(...args);
  if (id === 'setContext') {
    contextKeys.set(args[0], args[1]);
    resolvePendingViews();
    return undefined;
  }
  if (id === 'vscode.open' && args[0] && /^https?$/.test(Uri.parse(args[0]).scheme)) return vscode.env.openExternal(args[0]);
  if (id.endsWith('.focus') && contributedViews.has(id.slice(0, -'.focus'.length))) {
    send({ type: 'webviewShow', viewId: id.slice(0, -'.focus'.length) });
    return undefined;
  }
  logOnce('warn', `The host does not support the command ${id}`);
  return undefined;
}

function registerCommand(id, fn, thisArg) {
  commandHandlers.set(id, thisArg ? fn.bind(thisArg) : fn);
  return new Disposable(() => commandHandlers.delete(id));
}

// VS Code always has one editor group. Some extensions wait in `activate` until they see it.
const activeTabGroup = { tabs: [], activeTab: undefined, isActive: true, viewColumn: enums.ViewColumn.One };

const vscode = {
  ...types,
  ...enums,
  version: '1.96.0',
  extensions: namespace('extensions', {
    all: [extension],
    getExtension: (id) => (String(id).toLowerCase() === extension.id.toLowerCase() ? extension : undefined),
    ...events('onDidChange'),
  }),
  commands: namespace('commands', {
    registerCommand,
    registerTextEditorCommand: registerCommand,
    executeCommand,
    getCommands: async () => [...commandHandlers.keys()],
  }),
  window: namespace('window', {
    showInformationMessage: notify('info'),
    showWarningMessage: notify('warn'),
    showErrorMessage: notify('error'),
    showQuickPick: async () => undefined,
    showInputBox: async () => undefined,
    showOpenDialog: async () => undefined,
    showSaveDialog: async () => undefined,
    showWorkspaceFolderPick: async () => undefined,
    showTextDocument: async () => { throw new Error('The host cannot open an editor yet'); },
    showNotebookDocument: async () => { throw new Error('The host cannot open a notebook yet'); },
    setStatusBarMessage: () => new Disposable(),
    createOutputChannel,
    createTerminal,
    createStatusBarItem,
    createWebviewPanel,
    createTextEditorDecorationType: () => ({ key: crypto.randomUUID(), dispose: () => {} }),
    registerWebviewViewProvider: (viewId, provider) => {
      pendingViews.set(viewId, provider);
      // The extension can still set context keys after this call. It can also show a loading page while `activate` waits.
      setImmediate(resolvePendingViews);
      return new Disposable(() => pendingViews.delete(viewId));
    },
    registerCustomEditorProvider: registerNothing,
    registerFileDecorationProvider: registerNothing,
    registerTerminalLinkProvider: registerNothing,
    registerTerminalProfileProvider: registerNothing,
    registerTreeDataProvider: registerNothing,
    registerUriHandler: registerNothing,
    registerWebviewPanelSerializer: registerNothing,
    withProgress: async (_options, task) => task({ report: () => {} }, new CancellationTokenSource().token),
    state: { focused: true, active: true },
    activeColorTheme: { kind: process.env.COBALT_THEME_KIND === 'light' ? enums.ColorThemeKind.Light : enums.ColorThemeKind.Dark },
    activeTextEditor: undefined, activeNotebookEditor: undefined, activeTerminal: undefined,
    visibleTextEditors: [], visibleNotebookEditors: [], terminals: [],
    tabGroups: {
      all: [activeTabGroup], activeTabGroup, close: async () => false,
      ...events('onDidChangeTabGroups', 'onDidChangeTabs'),
    },
    ...events(
      'onDidChangeActiveTextEditor', 'onDidChangeVisibleTextEditors', 'onDidChangeTextEditorSelection', 'onDidChangeTextEditorVisibleRanges',
      'onDidChangeTextEditorOptions', 'onDidChangeTextEditorViewColumn', 'onDidChangeActiveNotebookEditor', 'onDidChangeVisibleNotebookEditors',
      'onDidChangeNotebookEditorSelection', 'onDidChangeNotebookEditorVisibleRanges', 'onDidChangeActiveTerminal', 'onDidOpenTerminal', 'onDidCloseTerminal', 'onDidChangeTerminalState',
      'onDidChangeTerminalShellIntegration', 'onDidStartTerminalShellExecution', 'onDidEndTerminalShellExecution', 'onDidChangeWindowState',
      'onDidChangeActiveColorTheme',
    ),
  }),
  workspace: namespace('workspace', {
    name: path.basename(workspaceRoot),
    rootPath: workspaceRoot,
    workspaceFile: undefined,
    workspaceFolders,
    isTrusted: true,
    textDocuments: [], notebookDocuments: [],
    getConfiguration,
    getWorkspaceFolder,
    asRelativePath: (target) => {
      const uri = typeof target === 'string' ? Uri.file(target) : target;
      const folder = getWorkspaceFolder(uri);
      return folder ? path.relative(folder.uri.fsPath, uri.fsPath).replace(/\\/g, '/') : uri.fsPath;
    },
    findFiles: async () => [],
    updateWorkspaceFolders: () => false,
    openTextDocument,
    openNotebookDocument: async () => { throw new Error('The host cannot open a notebook yet'); },
    // `false` tells the extension that its edit did not happen.
    applyEdit: async () => { log('warn', 'The host cannot apply an edit yet'); return false; },
    saveAll: async () => false,
    createFileSystemWatcher: () => ({ ...events('onDidChange', 'onDidCreate', 'onDidDelete'), dispose: () => {} }),
    registerTextDocumentContentProvider: (scheme, provider) => {
      contentProviders.set(scheme, provider);
      return new Disposable(() => contentProviders.delete(scheme));
    },
    registerFileSystemProvider: registerNothing,
    registerNotebookSerializer: registerNothing,
    fs: fileSystem,
    onDidChangeConfiguration: configurationChanged.event,
    ...events(
      'onDidChangeWorkspaceFolders', 'onDidOpenTextDocument', 'onDidCloseTextDocument', 'onDidChangeTextDocument', 'onDidSaveTextDocument',
      'onWillSaveTextDocument', 'onDidOpenNotebookDocument', 'onDidCloseNotebookDocument', 'onDidChangeNotebookDocument',
      'onDidSaveNotebookDocument', 'onWillSaveNotebookDocument', 'onDidCreateFiles', 'onDidDeleteFiles', 'onDidRenameFiles',
      'onWillCreateFiles', 'onWillDeleteFiles', 'onWillRenameFiles', 'onDidGrantWorkspaceTrust',
    ),
  }),
  languages: namespace('languages', {
    getDiagnostics: () => [],
    getLanguages: async () => [],
    match: () => 0,
    setTextDocumentLanguage: async (document) => document,
    createDiagnosticCollection: (name) => ({
      name, set: () => {}, delete: () => {}, clear: () => {}, forEach: () => {}, get: () => [], has: () => false, dispose: () => {},
    }),
    registerCodeActionsProvider: registerNothing,
    registerCodeLensProvider: registerNothing,
    registerCompletionItemProvider: registerNothing,
    registerDefinitionProvider: registerNothing,
    registerHoverProvider: registerNothing,
    registerInlineCompletionItemProvider: registerNothing,
    ...events('onDidChangeDiagnostics'),
  }),
  comments: namespace('comments', { createCommentController }),
  env: namespace('env', {
    appName: 'Cobalt',
    appRoot: path.dirname(process.execPath),
    appHost: 'desktop',
    uriScheme: 'cobalt',
    language: 'en',
    machineId: 'cobalt-local',
    sessionId: crypto.randomUUID(),
    shell: process.env.SHELL || process.env.ComSpec || '',
    uiKind: enums.UIKind.Desktop,
    remoteName: undefined,
    isNewAppInstall: false,
    isTelemetryEnabled: false,
    logLevel: enums.LogLevel.Info,
    asExternalUri: async (uri) => uri,
    openExternal: (uri) => { send({ type: 'openExternal', url: String(uri) }); return Promise.resolve(true); },
    clipboard: {
      readText: () => Promise.resolve(''),
      writeText: (text) => { send({ type: 'clipboardWrite', text: String(text) }); return Promise.resolve(); },
    },
    ...events('onDidChangeShell', 'onDidChangeTelemetryEnabled', 'onDidChangeLogLevel'),
  }),
};

const origLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (request === 'vscode') return vscode;
  return origLoad.apply(this, arguments);
};
// Bun does not call `Module._load` for `require`.
if (process.versions.bun) {
  Bun.plugin({
    name: 'vscode',
    setup: (build) => build.module('vscode', () => ({ loader: 'object', exports: { ...vscode, default: vscode } })),
  });
}

// ---------------------------------------------------------------------------------------------------------------------
// Protocol and start
// ---------------------------------------------------------------------------------------------------------------------

function handleMessage(msg) {
  switch (msg.type) {
    case 'executeCommand':
      if (commandHandlers.has(msg.id)) {
        Promise.resolve()
          .then(() => commandHandlers.get(msg.id)(...(msg.args || [])))
          .catch((err) => log('error', describeError(err)));
      }
      break;
    case 'secretValue': {
      const resolve = secretRequests.get(msg.id);
      secretRequests.delete(msg.id);
      if (resolve) resolve(msg.value);
      break;
    }
    case 'notifyResult': {
      const answer = openQuestions.get(msg.id);
      openQuestions.delete(msg.id);
      if (answer) answer(msg.index);
      break;
    }
    case 'webviewMessage': {
      const handler = webviewMessageHandlers.get(msg.viewId);
      if (handler) handler(msg.message);
      break;
    }
  }
}

const secretsChanged = new EventEmitter();
const context = {
  subscriptions: [],
  extension,
  extensionPath: extDir,
  extensionUri: extension.extensionUri,
  extensionMode: enums.ExtensionMode.Production,
  asAbsolutePath: (rel) => path.join(extDir, rel),
  globalStorageUri: Uri.file(path.join(storageDir, 'global')),
  globalStoragePath: path.join(storageDir, 'global'),
  storageUri: Uri.file(workspaceStorageDir),
  storagePath: workspaceStorageDir,
  logUri: Uri.file(path.join(storageDir, 'logs')),
  logPath: path.join(storageDir, 'logs'),
  environmentVariableCollection: {
    persistent: false, description: undefined,
    replace: () => {}, append: () => {}, prepend: () => {}, get: () => undefined, forEach: () => {}, delete: () => {}, clear: () => {},
    getScoped() { return this; },
  },
  secrets: {
    get: (k) => {
      if (secretCache.has(k)) return Promise.resolve(secretCache.get(k));
      return new Promise((resolve) => {
        const id = nextSecretRequest++;
        secretRequests.set(id, resolve);
        send({ type: 'secretGet', id, key: k });
      });
    },
    store: (k, v) => {
      secretCache.set(k, v);
      send({ type: 'secretStore', key: k, value: v });
      secretsChanged.fire({ key: k });
      return Promise.resolve();
    },
    delete: (k) => {
      secretCache.set(k, undefined);
      send({ type: 'secretDelete', key: k });
      secretsChanged.fire({ key: k });
      return Promise.resolve();
    },
    onDidChange: secretsChanged.event,
  },
  globalState: createMemento(path.join(storageDir, 'state.json')),
  workspaceState: createMemento(path.join(workspaceStorageDir, 'state.json')),
};

let loadedModule;

async function shutDown() {
  // An extension that hangs in `deactivate` must not keep the process.
  setTimeout(() => process.exit(0), 2000).unref();
  try {
    if (loadedModule && typeof loadedModule.deactivate === 'function') await loadedModule.deactivate();
    for (const item of context.subscriptions.reverse()) if (item && typeof item.dispose === 'function') item.dispose();
  } catch (err) {
    log('error', `deactivate() failed: ${describeError(err)}`);
  }
  process.exit(0);
}

const rl = readline.createInterface({ input: process.stdin });
rl.on('line', (line) => {
  try {
    handleMessage(JSON.parse(line));
  } catch (err) {
    log('error', `Invalid host RPC line: ${err.message}`);
  }
});
rl.on('close', shutDown);

async function start() {
  if (!extDir || !extMain) {
    send({ type: 'activationFailed', text: 'The extension has no entry point, so the host cannot run it.' });
    return;
  }
  for (const dir of [context.globalStoragePath, context.storagePath, context.logPath]) fs.mkdirSync(dir, { recursive: true });
  const startedAt = performance.now();
  try {
    loadedModule = require(path.resolve(extDir, extMain));
    if (loadedModule && typeof loadedModule.activate === 'function') extension.exports = await loadedModule.activate(context);
  } catch (err) {
    log('error', describeError(err));
    send({ type: 'activationFailed', text: String((err && err.message) || err) });
    return;
  }
  extension.isActive = true;
  send({ type: 'activated', milliseconds: Math.round(performance.now() - startedAt) });
}

start();
