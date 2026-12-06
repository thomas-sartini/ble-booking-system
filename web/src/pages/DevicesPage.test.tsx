import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedDevice } from '../mocks/bleStore'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn())

function seedTypical() {
  const pixel = seedDevice({ name: 'Pixel 8', createdAt: '2026-11-26T13:00:00Z' })
  const old = seedDevice({ name: 'Old iPhone', createdAt: '2026-10-01T08:00:00Z', revokedAt: '2026-11-20T09:30:00Z' })
  return { pixel, old }
}

const rows = () => screen.getAllByRole('row').slice(1)

describe('DevicesPage', () => {
  it('lists own devices newest first with name, registration time and blocked state', async () => {
    seedTypical()
    renderApp('/account/devices')
    expect(screen.getByRole('status')).toHaveTextContent('Loading devices')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { name: 'My devices' })).toBeInTheDocument()
    expect(rows()).toHaveLength(2)
    expect(rows()[0]).toHaveTextContent('Pixel 8')
    expect(rows()[0]).toHaveTextContent('Thu, 26 Nov 2026, 14:00') // UTC → Zurich
    expect(rows()[0]).toHaveTextContent('Active')
    expect(within(rows()[0]).getByRole('button', { name: 'Block Pixel 8' })).toBeInTheDocument()
    expect(rows()[1]).toHaveTextContent('Old iPhone')
    expect(rows()[1]).toHaveTextContent('Blocked')
    expect(rows()[1]).toHaveTextContent('since Fri, 20 Nov 2026, 10:30')
    expect(within(rows()[1]).queryByRole('button')).not.toBeInTheDocument()
  })

  it('shows the empty state', async () => {
    renderApp('/account/devices')
    expect(await screen.findByText('No devices registered')).toBeInTheDocument()
  })

  it('shows the error state and recovers on Retry', async () => {
    let fail = true
    server.use(http.get(`${API}/devices`, () => (fail ? HttpResponse.text('boom', { status: 500 }) : undefined)))
    renderApp('/account/devices')
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText('No devices registered')).toBeInTheDocument()
  })

  it('is linked from the Account navigation for every role', async () => {
    renderApp('/resources')
    const nav = await screen.findByRole('navigation', { name: 'Account' })
    expect(within(nav).getByRole('link', { name: 'My devices' })).toHaveAttribute('href', '/account/devices')
  })
})

describe('block flow', () => {
  it('asks for confirmation, sends DELETE and shows the device as blocked', async () => {
    const { pixel } = seedTypical()
    const deleted: string[] = []
    server.use(http.delete(`${API}/devices/:id`, ({ params }) => { deleted.push(String(params.id)) }))
    renderApp('/account/devices')
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Block Pixel 8' }))

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Block this device?')
    expect(dialog).toHaveTextContent('Pixel 8')
    expect(deleted).toEqual([]) // nothing sent before confirming

    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, block device' }))
    expect(await screen.findByText('Pixel 8 has been blocked.')).toBeInTheDocument()
    expect(deleted).toEqual([String(pixel)])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(within(rows()[0]).queryByRole('button')).not.toBeInTheDocument())
    expect(rows()[0]).toHaveTextContent('Blocked')
  })

  it('keeps the device when the user dismisses the dialog', async () => {
    seedTypical()
    let deletes = 0
    server.use(http.delete(`${API}/devices/:id`, () => { deletes++ }))
    renderApp('/account/devices')
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Block Pixel 8' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Keep device' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(deletes).toBe(0)
    expect(rows()[0]).toHaveTextContent('Active')
  })

  it('closes, explains and refreshes when the device is gone (404)', async () => {
    seedTypical()
    server.use(http.delete(`${API}/devices/:id`, () => HttpResponse.json({ code: 'NOT_FOUND' }, { status: 404 })))
    renderApp('/account/devices')
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Block Pixel 8' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, block device' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This device no longer exists.')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('keeps the dialog open with the message on other errors', async () => {
    seedTypical()
    server.use(http.delete(`${API}/devices/:id`, () => HttpResponse.text('boom', { status: 500 })))
    renderApp('/account/devices')
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Block Pixel 8' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, block device' }))
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    expect(within(dialog).getByRole('button', { name: 'Yes, block device' })).toBeEnabled()
  })

  it('does not send DELETE twice on a double click', async () => {
    seedTypical()
    let deletes = 0
    server.use(http.delete(`${API}/devices/:id`, async () => {
      deletes++
      await delay(100)
      return new HttpResponse(null, { status: 204 })
    }))
    renderApp('/account/devices')
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Block Pixel 8' }))
    const confirm = await screen.findByRole('button', { name: 'Yes, block device' })
    await userEvent.dblClick(confirm)
    expect(confirm).toBeDisabled()
    await screen.findByText('Pixel 8 has been blocked.')
    expect(deletes).toBe(1)
  })
})
