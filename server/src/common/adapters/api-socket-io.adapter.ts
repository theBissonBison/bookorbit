import type { IncomingMessage, Server as HttpServer } from 'node:http';
import { IoAdapter } from '@nestjs/platform-socket.io';
import type { Server, ServerOptions } from 'socket.io';

const SOCKET_IO_PATH = '/socket.io';
export const API_SOCKET_IO_PATH = `/api/v1${SOCKET_IO_PATH}`;

/** The URL Socket.IO should see: a request under the API path, moved to the path Socket.IO listens on. */
export function toSocketIoUrl(url: string | undefined): string | undefined {
  if (!url?.startsWith(API_SOCKET_IO_PATH)) return url;
  const rest = url.slice(API_SOCKET_IO_PATH.length);
  return rest === '' || rest.startsWith('/') || rest.startsWith('?') ? `${SOCKET_IO_PATH}${rest}` : url;
}

/**
 * Serves live updates under the API path as well as at Socket.IO's default path, so an API client, and
 * any reverse proxy in front of it, needs nothing outside `/api`. The web client keeps the default path.
 */
export class ApiSocketIoAdapter extends IoAdapter {
  override createIOServer(port: number, options?: ServerOptions): Server {
    const server = super.createIOServer(port, options) as Server;
    if (port === 0 && this.httpServer) {
      const httpServer = this.httpServer as HttpServer;
      const rewrite = (request: IncomingMessage) => {
        request.url = toSocketIoUrl(request.url);
      };
      // Socket.IO matches the URL in its own listeners, so these have to run before them.
      httpServer.prependListener('request', rewrite);
      httpServer.prependListener('upgrade', rewrite);
    }
    return server;
  }
}
