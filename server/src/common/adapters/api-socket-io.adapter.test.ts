import { FastifyAdapter, type NestFastifyApplication } from '@nestjs/platform-fastify';
import { Test } from '@nestjs/testing';
import { WebSocketGateway, type OnGatewayConnection } from '@nestjs/websockets';
import { io, type Socket as ClientSocket } from 'socket.io-client';
import type { Socket } from 'socket.io';

import { API_SOCKET_IO_PATH, ApiSocketIoAdapter, toSocketIoUrl } from './api-socket-io.adapter';

@WebSocketGateway({ namespace: '/greeting' })
class GreetingGateway implements OnGatewayConnection {
  handleConnection(client: Socket) {
    client.emit('greeting', client.handshake.auth.token);
  }
}

describe('toSocketIoUrl', () => {
  it.each([
    ['/api/v1/socket.io/?EIO=4&transport=websocket', '/socket.io/?EIO=4&transport=websocket'],
    ['/api/v1/socket.io?EIO=4', '/socket.io?EIO=4'],
    ['/api/v1/socket.io', '/socket.io'],
    ['/socket.io/?EIO=4', '/socket.io/?EIO=4'],
    ['/api/v1/socket.iox', '/api/v1/socket.iox'],
    ['/api/v1/books', '/api/v1/books'],
  ])('turns %s into %s', (url, expected) => {
    expect(toSocketIoUrl(url)).toBe(expected);
  });
});

describe('ApiSocketIoAdapter', () => {
  let app: NestFastifyApplication;
  let origin: string;

  beforeAll(async () => {
    const module = await Test.createTestingModule({ providers: [GreetingGateway] }).compile();
    app = module.createNestApplication<NestFastifyApplication>(new FastifyAdapter(), { logger: false });
    app.useWebSocketAdapter(new ApiSocketIoAdapter(app));
    await app.listen(0, '127.0.0.1');
    origin = await app.getUrl();
  });

  afterAll(async () => {
    await app.close();
  });

  function greeting(path: string, transport: 'websocket' | 'polling'): Promise<string> {
    return new Promise((resolve, reject) => {
      const client: ClientSocket = io(`${origin}/greeting`, {
        path,
        transports: [transport],
        auth: { token: 'hello' },
        reconnection: false,
        forceNew: true,
      });
      const finish = (settle: () => void) => {
        client.close();
        settle();
      };
      client.on('greeting', (message: string) => finish(() => resolve(message)));
      client.on('connect_error', (error) => finish(() => reject(error)));
    });
  }

  it.each([
    [API_SOCKET_IO_PATH, 'websocket'],
    [API_SOCKET_IO_PATH, 'polling'],
    ['/socket.io', 'websocket'],
    ['/socket.io', 'polling'],
  ] as const)('answers at %s over %s', async (path, transport) => {
    await expect(greeting(path, transport)).resolves.toBe('hello');
  });
});
