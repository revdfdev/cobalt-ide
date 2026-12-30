// Starts the extension host of VS Code and connects it to the port of Cobalt instead of a pipe.
import net from 'node:net';
import { syncBuiltinESMExports } from 'node:module';
import { pathToFileURL } from 'node:url';

const { COBALT_HOST_PORT: port, COBALT_HOST_TOKEN: token, COBALT_HOST_BOOTSTRAP: bootstrap, VSCODE_EXTHOST_IPC_HOOK: pipeName } = process.env;
delete process.env.COBALT_HOST_PORT;
delete process.env.COBALT_HOST_TOKEN;
delete process.env.COBALT_HOST_BOOTSTRAP;

const createConnection = net.createConnection;
net.createConnection = function (target, ...rest) {
  if (target !== pipeName) return createConnection.call(this, target, ...rest);
  net.createConnection = createConnection;
  syncBuiltinESMExports();
  const socket = createConnection.call(this, { host: '127.0.0.1', port: Number(port), noDelay: true }, ...rest);
  socket.write(token);
  return socket;
};
syncBuiltinESMExports();

await import(pathToFileURL(bootstrap).href);
