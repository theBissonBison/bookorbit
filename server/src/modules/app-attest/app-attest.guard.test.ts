import { Controller, Get } from '@nestjs/common';
import { FastifyAdapter, type NestFastifyApplication } from '@nestjs/platform-fastify';
import { Test } from '@nestjs/testing';

import { OFFICIAL_APP_ROUTE_KEY, RequireAppAttest } from './app-attest.guard';
import { APP_ATTEST_HEADERS } from './app-attest.service';

@Controller('probe')
@RequireAppAttest({ releaseOnly: true })
class ProbeController {
  @Get()
  read() {
    return { ok: true };
  }
}

describe('RequireAppAttest', () => {
  let app: NestFastifyApplication;

  beforeAll(async () => {
    const module = await Test.createTestingModule({ controllers: [ProbeController] }).compile();
    app = module.createNestApplication<NestFastifyApplication>(new FastifyAdapter(), { logger: false });
    await app.init();
    await app.getHttpAdapter().getInstance().ready();
  });

  afterAll(async () => {
    await app.close();
  });

  it('marks the route without closing it, whether or not assertion headers are sent', async () => {
    const forged = { [APP_ATTEST_HEADERS.keyId]: 'A'.repeat(43) + '=', [APP_ATTEST_HEADERS.assertion]: 'AAAA' };
    expect(Reflect.getMetadata(OFFICIAL_APP_ROUTE_KEY, ProbeController)).toBe(true);
    expect((await app.inject({ method: 'GET', url: '/probe' })).statusCode).toBe(200);
    expect((await app.inject({ method: 'GET', url: '/probe', headers: forged })).statusCode).toBe(200);
  });
});
