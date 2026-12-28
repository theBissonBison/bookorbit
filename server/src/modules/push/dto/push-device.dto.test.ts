import { plainToInstance } from 'class-transformer';
import { validate } from 'class-validator';

import { RegisterPushDeviceDto } from './push-device.dto';

const DEVICE = {
  endpoint: 'https://fcm.googleapis.com/fcm/send/abc:APA91',
  p256dh: 'BCVxsr7N_eNg',
  auth: 'BTBZMqHH6r4Tts7J_aSIgg==',
  label: 'Pixel',
};

async function invalid(overrides: Record<string, unknown>) {
  const dto = plainToInstance(RegisterPushDeviceDto, { ...DEVICE, ...overrides });
  return (await validate(dto, { whitelist: true, forbidNonWhitelisted: true })).map(({ property }) => property);
}

describe('RegisterPushDeviceDto', () => {
  it('takes what a push service hands out', async () => expect(await invalid({})).toEqual([]));

  it.each([
    ['another scheme', { endpoint: 'file:///etc/passwd' }, 'endpoint'],
    ['spaces', { endpoint: 'https://push.example/a b' }, 'endpoint'],
    ['an endless address', { endpoint: `https://push.example/${'x'.repeat(2000)}` }, 'endpoint'],
    ['no address', { endpoint: undefined }, 'endpoint'],
    ['a key of another alphabet', { p256dh: 'abc$' }, 'p256dh'],
    ['a long secret', { auth: 'x'.repeat(51) }, 'auth'],
    ['a long label', { label: 'x'.repeat(101) }, 'label'],
    ['another field', { userId: 1 }, 'userId'],
  ])('refuses %s', async (_case, overrides, property) => expect(await invalid(overrides)).toEqual([property]));
});
