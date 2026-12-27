import { validate } from 'class-validator';

import { CreateOpdsUserDto } from '../../opds/dto/create-opds-user.dto';
import { ChangePasswordDto } from './change-password.dto';
import { RegisterDto } from './register.dto';
import { ResetPasswordDto } from './reset-password.dto';
import { SetupDto } from './setup.dto';

async function refusedFields(dto: object): Promise<string[]> {
  return (await validate(dto)).map((error) => error.property);
}

describe('password rule', () => {
  const account = { username: 'reader', name: 'Reader', email: 'reader@example.com' };
  const forms: Array<[string, string, (password: string) => object]> = [
    ['setup', 'password', (password) => Object.assign(new SetupDto(), { ...account, password })],
    ['registration', 'password', (password) => Object.assign(new RegisterDto(), { ...account, password })],
    ['password reset', 'newPassword', (newPassword) => Object.assign(new ResetPasswordDto(), { token: 't', newPassword })],
    ['password change', 'newPassword', (newPassword) => Object.assign(new ChangePasswordDto(), { currentPassword: 'old', newPassword })],
    ['OPDS account', 'password', (password) => Object.assign(new CreateOpdsUserDto(), { username: 'reader', password })],
  ];

  it.each(forms)('asks only for six characters on %s', async (_name, field, build) => {
    for (const password of ['abcdef', '123456', 'ABCDEF', '      ']) expect(await refusedFields(build(password)), password).toEqual([]);
    expect(await refusedFields(build('abcde'))).toEqual([field]);
  });
});
