import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import { Permission, PERMISSION_LABELS, type CreateApiKeyRequest } from '@bookorbit/types'
import ApiKeyCreateDialog from './ApiKeyCreateDialog.vue'

const LIBRARIES = [
  { id: 1, name: 'Fiction' },
  { id: 2, name: 'Comics' },
]

function mountDialog(props: Record<string, unknown> = {}) {
  return mount(ApiKeyCreateDialog, {
    props: {
      open: true,
      maxLifetimeDays: null,
      ownerIsSuperuser: false,
      ownerPermissions: [Permission.ApiKeys, Permission.KoboSync, Permission.OpdsAccess],
      libraries: LIBRARIES,
      ...props,
    },
    attachTo: document.body,
  })
}

function dialog(): HTMLElement {
  return document.body.querySelector<HTMLElement>('[role="dialog"]')!
}

function radios(name: string): HTMLInputElement[] {
  return [...dialog().querySelectorAll<HTMLInputElement>(`input[type="radio"][name$="-${name}"]`)]
}

function checkedValue(name: string): string | undefined {
  return radios(name).find((input) => input.checked)?.value
}

async function typeName(value: string) {
  const input = dialog().querySelector<HTMLInputElement>('input[type="text"]')!
  input.value = value
  input.dispatchEvent(new Event('input'))
  await flushPromises()
}

async function choose(name: string, value: string) {
  const input = radios(name).find((radio) => radio.value === value)!
  input.checked = true
  input.dispatchEvent(new Event('change'))
  await flushPromises()
}

async function submit() {
  dialog().querySelector('form')!.dispatchEvent(new Event('submit'))
  await flushPromises()
}

describe('ApiKeyCreateDialog', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('starts on a full access key that never expires, with no limits to fill in', async () => {
    const wrapper = mountDialog({ ownerIsSuperuser: true })
    await flushPromises()

    expect(checkedValue('scope')).toBe('full')
    expect(checkedValue('expiry')).toBe('never')
    expect(radios('access')).toEqual([])
    expect(radios('libraries')).toEqual([])
    expect(dialog().querySelectorAll('input[type="checkbox"]')).toHaveLength(0)

    await typeName('Phone')
    await submit()

    const [request] = wrapper.emitted('submit')![0] as [CreateApiKeyRequest]
    expect(request).toEqual({ name: 'Phone', fullAccess: true, expiresInDays: null })
    wrapper.unmount()
  })

  it('starts a limited key read-only, for every library', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await choose('scope', 'limited')

    expect(checkedValue('access')).toBe('read')
    expect(checkedValue('libraries')).toBe('all')
    expect(radios('expiry').map((input) => input.value)).toEqual(['30', '90', '365', 'never'])

    await typeName('  Backup  ')
    await submit()

    const [request] = wrapper.emitted('submit')![0] as [CreateApiKeyRequest]
    expect(request).toEqual({
      name: 'Backup',
      fullAccess: false,
      access: 'read',
      permissions: [],
      admin: false,
      libraryIds: null,
      expiresInDays: null,
    })
    wrapper.unmount()
  })

  it('hides Never and longer presets under a server cap', async () => {
    const wrapper = mountDialog({ maxLifetimeDays: 90 })
    await flushPromises()

    expect(radios('expiry').map((input) => input.value)).toEqual(['30', '90'])
    wrapper.unmount()
  })

  it('offers only the permissions its owner holds, never the one that creates keys', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await choose('scope', 'limited')

    const labels = [...dialog().querySelectorAll('input[type="checkbox"]')].map((input) => input.closest('label')?.textContent?.trim())
    expect(labels).toEqual([PERMISSION_LABELS[Permission.KoboSync], PERMISSION_LABELS[Permission.OpdsAccess]])
    wrapper.unmount()
  })

  it('shows administrator access only to an administrator, and never alongside a library limit', async () => {
    const plain = mountDialog()
    await flushPromises()
    await choose('scope', 'limited')
    expect(dialog().textContent).not.toContain('Administrator access')
    plain.unmount()

    const wrapper = mountDialog({ ownerIsSuperuser: true })
    await flushPromises()
    await choose('scope', 'limited')
    const adminBox = [...dialog().querySelectorAll<HTMLInputElement>('input[type="checkbox"]')].find((input) =>
      input.closest('label')?.textContent?.includes('Administrator access'),
    )!
    expect(adminBox.disabled).toBe(false)

    await choose('libraries', 'some')
    expect(adminBox.disabled).toBe(true)

    await choose('libraries', 'all')
    adminBox.checked = true
    adminBox.dispatchEvent(new Event('change'))
    await flushPromises()
    expect(radios('libraries').find((input) => input.value === 'some')!.disabled).toBe(true)

    await typeName('Server automation')
    await submit()
    const [request] = wrapper.emitted('submit')![0] as [CreateApiKeyRequest]
    expect(request).toMatchObject({ admin: true, permissions: [], libraryIds: null })
    wrapper.unmount()
  })

  it('will not submit a library-limited key with no library chosen', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await choose('scope', 'limited')
    await typeName('Comics only')

    await choose('libraries', 'some')
    await submit()
    expect(wrapper.emitted('submit')).toBeUndefined()

    const comics = [...dialog().querySelectorAll<HTMLInputElement>('input[type="checkbox"]')].find(
      (input) => input.closest('label')?.textContent?.trim() === 'Comics',
    )!
    comics.checked = true
    comics.dispatchEvent(new Event('change'))
    await flushPromises()
    await submit()

    const [request] = wrapper.emitted('submit')![0] as [CreateApiKeyRequest]
    expect(request.libraryIds).toEqual([2])
    wrapper.unmount()
  })
})
