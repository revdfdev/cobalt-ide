'use strict';
// Puts a token check in front of js-debug on Windows, where js-debug can listen only on TCP or a named pipe.
// Cobalt starts it as `node cobalt-dap-proxy.js <dapDebugServer.js> <pipe>` and gives the token in COBALT_DAP_TOKEN.
// The first line of the output is `COBALT_DAP_PORT=<port>`. A client sends the token and a line feed first.
// The proxy stops js-debug and exits when its standard input closes.

const net = require('net');
const crypto = require('crypto');
const { spawn } = require('child_process');

const [, , serverScript, pipe] = process.argv;
const token = Buffer.from(process.env.COBALT_DAP_TOKEN || '', 'utf8');
delete process.env.COBALT_DAP_TOKEN;
if (!serverScript || !pipe || token.length < 32) {
  console.error('cobalt-dap-proxy: missing arguments or token');
  process.exit(2);
}

const TOKEN_TIMEOUT_MS = 5000;
const PIPE_RETRY_MS = 100;
const PIPE_ATTEMPTS = 300;

let adapter = null;

function connectPipe(attempt, callback) {
  const upstream = net.connect(pipe);
  upstream.once('connect', () => callback(upstream, null));
  upstream.once('error', error => {
    upstream.destroy();
    if (attempt >= PIPE_ATTEMPTS) {
      callback(null, error);
      return;
    }
    setTimeout(() => connectPipe(attempt + 1, callback), PIPE_RETRY_MS);
  });
}

function bridge(client, rest) {
  connectPipe(0, (upstream, error) => {
    if (!upstream) {
      console.error(`cobalt-dap-proxy: ${error}`);
      client.destroy();
      return;
    }
    if (rest.length > 0) {
      upstream.write(rest);
    }
    client.on('error', () => upstream.destroy());
    upstream.on('error', () => client.destroy());
    client.on('close', () => upstream.destroy());
    upstream.on('close', () => client.destroy());
    client.pipe(upstream);
    upstream.pipe(client);
  });
}

const proxy = net.createServer(client => {
  let received = Buffer.alloc(0);
  const timer = setTimeout(() => client.destroy(), TOKEN_TIMEOUT_MS);
  const onData = chunk => {
    received = Buffer.concat([received, chunk]);
    const end = received.indexOf(0x0a);
    if (end < 0) {
      if (received.length > token.length) {
        client.destroy();
      }
      return;
    }
    client.removeListener('data', onData);
    client.pause();
    clearTimeout(timer);
    const offered = received.subarray(0, end);
    if (offered.length !== token.length || !crypto.timingSafeEqual(offered, token)) {
      client.destroy();
      return;
    }
    bridge(client, received.subarray(end + 1));
  };
  client.on('data', onData);
  client.on('error', () => client.destroy());
});

proxy.listen(0, '127.0.0.1', () => {
  process.stdout.write(`COBALT_DAP_PORT=${proxy.address().port}\n`);
  adapter = spawn(process.execPath, [serverScript, pipe], { stdio: ['ignore', 'inherit', 'inherit'] });
  adapter.on('exit', code => process.exit(code === null ? 1 : code));
});

process.stdin.on('end', () => {
  if (adapter) {
    adapter.kill();
  }
  process.exit(0);
});
process.stdin.resume();
