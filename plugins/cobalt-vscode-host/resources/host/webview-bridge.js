(function (values, send) {
  const REFERENCE = '$$vscode_array_buffer_reference$$';
  // The position in this list plus one is the number that VS Code uses for the type.
  const viewTypes = [Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array, Float32Array, Float64Array, BigInt64Array, BigUint64Array];
  const post = (channel, data, buffers) => send(JSON.stringify({ channel, data, buffers: buffers || [] }));

  const toBase64 = (buffer) => {
    const bytes = new Uint8Array(buffer);
    let text = '';
    for (let start = 0; start < bytes.length; start += 0x8000) text += String.fromCharCode.apply(null, bytes.subarray(start, start + 0x8000));
    return btoa(text);
  };
  const fromBase64 = (text) => Uint8Array.from(atob(text), (character) => character.charCodeAt(0)).buffer;

  const postMessage = (message) => {
    const buffers = [];
    const indexOf = (buffer) => {
      if (!buffers.includes(buffer)) buffers.push(buffer);
      return buffers.indexOf(buffer);
    };
    const json = JSON.stringify(message, (_key, value) => {
      if (value instanceof ArrayBuffer) return { [REFERENCE]: true, index: indexOf(value) };
      const type = viewTypes.findIndex((viewType) => value instanceof viewType) + 1;
      if (type > 0) return { [REFERENCE]: true, index: indexOf(value.buffer), view: { type, byteLength: value.byteLength, byteOffset: value.byteOffset } };
      return value;
    });
    post('message', json === undefined ? 'null' : json, buffers.map(toBase64));
  };

  let state = values.state ? JSON.parse(values.state) : undefined;
  let isAcquired = false;
  window.acquireVsCodeApi = () => {
    if (isAcquired) throw new Error('An instance of the VS Code API has already been acquired');
    isAcquired = true;
    return Object.freeze({
      postMessage,
      getState: () => state,
      setState: (newState) => {
        state = newState;
        post('state', JSON.stringify(newState === undefined ? null : newState));
        return newState;
      },
    });
  };

  window.__cobaltReceive = (json, encodedBuffers) => {
    const buffers = encodedBuffers.map(fromBase64);
    const data = JSON.parse(json, buffers.length === 0 ? undefined : (_key, value) => {
      if (!value || !value[REFERENCE]) return value;
      const buffer = buffers[value.index];
      if (!value.view) return buffer;
      const ViewType = viewTypes[value.view.type - 1];
      return new ViewType(buffer, value.view.byteOffset, value.view.byteLength / ViewType.BYTES_PER_ELEMENT);
    });
    // As in VS Code, a message has the origin of the page. Some pages reject another origin.
    window.dispatchEvent(new MessageEvent('message', { data, origin: window.origin, source: window }));
  };

  const setThemeClass = (name) => {
    document.body.classList.remove('vscode-light', 'vscode-dark');
    document.body.classList.add(name);
    document.body.dataset.vscodeThemeKind = name;
  };
  window.__cobaltTheme = (css, name) => {
    document.getElementById('_defaultStyles').textContent = css;
    setThemeClass(name);
  };

  document.addEventListener('click', (event) => {
    if (event.defaultPrevented) return;
    const link = event.composedPath().find((node) => node.tagName && node.tagName.toLowerCase() === 'a' && node.href);
    if (!link) return;
    event.preventDefault();
    const address = link.getAttribute('href') || '';
    if (address === '#') window.scrollTo(0, 0);
    else if (address.startsWith('#')) document.getElementById(decodeURIComponent(address.slice(1)))?.scrollIntoView();
    else post('link', link.href.baseVal || link.href);
  });

  document.addEventListener('DOMContentLoaded', () => {
    setThemeClass(values.theme);
    post('loaded', values.load);
  });
});
