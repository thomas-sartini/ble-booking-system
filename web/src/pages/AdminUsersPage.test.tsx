import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { getUser, seedInvitation, seedUser } from '../mocks/accountStore'
import { adminUser } from '../mocks/fixtures'
import { problem } from '../mocks/handlers'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

/** Rows of the first table (the users); the second table lists the open invitations. */
const userRows = () => within(screen.getAllByRole('table')[0]).getAllByRole('row').slice(1)
const invitationTable = () => screen.getByRole('table', { name: 'Open invitations' })

function seedPeople() {
  seedUser({ firstName: 'Alice', lastName: 'Anderson', username: 'alice', role: 'STUDENT' })
  seedUser({ firstName: 'Bob', lastName: 'Baker', username: 'bob', role: 'STAFF' })
  seedUser({ firstName: 'Carol', lastName: 'Clark', username: 'carol', role: 'STUDENT', status: 'DEACTIVATED' })
}

async function openPage() {
  renderApp('/admin/users')
  await screen.findByRole('heading', { name: 'Users' })
  await screen.findAllByRole('table')
}

/** Records the body of every request of one kind; the default handler still answers. */
function recordBodies(method: 'patch' | 'post', path: string) {
  const bodies: unknown[] = []
  server.use(http[method](`${API}${path}`, async ({ request }) => { bodies.push(await request.clone().json()) }))
  return bodies
}

describe('AdminUsersPage', () => {
  it('lists users with name, email, role and status, and is linked in the admin navigation', async () => {
    seedPeople()
    await openPage()
    expect(screen.getAllByRole('columnheader').slice(0, 5).map((h) => h.textContent))
      .toEqual(['Name', 'Email', 'Role', 'Status', 'Actions'])
    expect(userRows()).toHaveLength(4)
    expect(userRows()[0]).toHaveTextContent('Ada Admin')
    expect(userRows()[0]).toHaveTextContent('@admin')
    expect(userRows()[0]).toHaveTextContent('admin@example.com')
    expect(userRows()[0]).toHaveTextContent('Admin')
    expect(userRows()[1]).toHaveTextContent('Alice Anderson')
    expect(userRows()[2]).toHaveTextContent('Staff')
    expect(userRows()[3]).toHaveTextContent('Deactivated')
    expect(within(userRows()[3]).getByRole('button', { name: 'Reactivate Carol Clark' })).toBeInTheDocument()
    expect(screen.getByText('4 users')).toBeInTheDocument()
    const nav = screen.getByRole('navigation', { name: 'Admin' })
    expect(within(nav).getByRole('link', { name: 'Users' })).toHaveAttribute('href', '/admin/users')
  })

  it('sends the filters and shows only matching users', async () => {
    const user = userEvent.setup()
    seedPeople()
    const queries: Record<string, string>[] = []
    server.use(http.get(`${API}/admin/users`, ({ request }) => {
      queries.push(Object.fromEntries(new URL(request.url).searchParams))
    }))
    await openPage()
    expect(queries[0]).toEqual({ page: '0', size: '20' })

    await user.type(screen.getByLabelText('Search'), 'baker')
    await user.selectOptions(screen.getByLabelText('Role'), 'STAFF')
    await user.selectOptions(screen.getByLabelText('Status'), 'ACTIVE')
    await user.click(screen.getByRole('button', { name: 'Apply filters' }))

    await waitFor(() => expect(userRows()).toHaveLength(1))
    expect(userRows()[0]).toHaveTextContent('Bob Baker')
    expect(queries.at(-1)).toEqual({ q: 'baker', role: 'STAFF', status: 'ACTIVE', page: '0', size: '20' })

    await user.click(screen.getByRole('button', { name: 'Reset' }))
    await waitFor(() => expect(userRows()).toHaveLength(4))
  })

  it('shows the empty state when no user matches', async () => {
    const user = userEvent.setup()
    await openPage()
    await user.type(screen.getByLabelText('Search'), 'nobody')
    await user.click(screen.getByRole('button', { name: 'Apply filters' }))
    expect(await screen.findByText('No user matches these filters.')).toBeInTheDocument()
  })

  it('edits name and role in a dialog', async () => {
    const user = userEvent.setup()
    seedPeople()
    const bodies = recordBodies('patch', '/admin/users/:id')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Edit Alice Anderson' }))

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Edit Alice Anderson')
    expect(within(dialog).getByLabelText('First name')).toHaveValue('Alice')
    await user.clear(within(dialog).getByLabelText('First name'))
    await user.type(within(dialog).getByLabelText('First name'), 'Alicia')
    await user.selectOptions(within(dialog).getByLabelText('Role'), 'STAFF')
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))

    expect(await screen.findByText('Alicia Anderson was updated.')).toBeInTheDocument()
    expect(bodies).toEqual([{ firstName: 'Alicia', lastName: 'Anderson', role: 'STAFF' }])
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(userRows()[1]).toHaveTextContent('Alicia Anderson')
    expect(userRows()[1]).toHaveTextContent('Staff')
  })

  it('does not send an edit with an empty name', async () => {
    const user = userEvent.setup()
    seedPeople()
    const bodies = recordBodies('patch', '/admin/users/:id')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Edit Alice Anderson' }))
    const dialog = await screen.findByRole('dialog')
    await user.clear(within(dialog).getByLabelText('Last name'))
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))
    expect(await within(dialog).findByText('First and last name are required.')).toBeInTheDocument()
    expect(bodies).toHaveLength(0)
  })

  it('asks for confirmation before deactivating, then marks the user as deactivated', async () => {
    const user = userEvent.setup()
    seedPeople()
    const bodies = recordBodies('patch', '/admin/users/:id')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Deactivate Bob Baker' }))

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Deactivate Bob Baker?')
    expect(dialog).toHaveTextContent('signed out everywhere')
    expect(bodies).toHaveLength(0) // nothing happened yet

    await user.click(within(dialog).getByRole('button', { name: 'Deactivate' }))
    expect(await screen.findByText('Bob Baker was deactivated and signed out everywhere.')).toBeInTheDocument()
    expect(bodies).toEqual([{ status: 'DEACTIVATED' }])
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(await screen.findByRole('button', { name: 'Reactivate Bob Baker' })).toBeInTheDocument()
    expect(getUser(3)?.status).toBe('DEACTIVATED')
  })

  it('does nothing when the deactivate dialog is dismissed', async () => {
    const user = userEvent.setup()
    seedPeople()
    const bodies = recordBodies('patch', '/admin/users/:id')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Deactivate Bob Baker' }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(bodies).toHaveLength(0)
  })

  it('reactivates a deactivated user without a dialog', async () => {
    const user = userEvent.setup()
    seedPeople()
    const bodies = recordBodies('patch', '/admin/users/:id')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Reactivate Carol Clark' }))
    expect(await screen.findByText('Carol Clark is active again.')).toBeInTheDocument()
    expect(bodies).toEqual([{ status: 'ACTIVE' }])
    expect(await screen.findByRole('button', { name: 'Deactivate Carol Clark' })).toBeInTheDocument()
  })

  it('does not offer to deactivate your own account', async () => {
    await openPage()
    expect(screen.getByRole('button', { name: 'Deactivate Ada Admin' })).toBeDisabled()
  })

  it('shows the reason in the dialog when the backend refuses a demotion', async () => {
    const user = userEvent.setup()
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Edit Ada Admin' }))
    const dialog = await screen.findByRole('dialog')
    await user.selectOptions(within(dialog).getByLabelText('Role'), 'STAFF')
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))
    expect(await within(dialog).findByText('You cannot deactivate or demote your own account.')).toBeInTheDocument()
    expect(getUser(1)?.role).toBe('ADMIN')

    server.use(http.patch(`${API}/admin/users/:id`, () => problem(409, 'LAST_ADMIN', 'x', '/admin/users/1')))
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))
    expect(await within(dialog).findByText('The last active administrator cannot be deactivated or demoted.')).toBeInTheDocument()
  })

  it('invites a user and lists the open invitation', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies('post', '/admin/invitations')
    await openPage()
    expect(screen.getByText('No open invitations')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Invite user' }))

    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByLabelText('Email'), 'New.Person@example.com')
    await user.selectOptions(within(dialog).getByLabelText('Role'), 'STAFF')
    await user.click(within(dialog).getByRole('button', { name: 'Send invitation' }))

    expect(await screen.findByText('Invitation for new.person@example.com created. The email is on its way.')).toBeInTheDocument()
    expect(bodies).toEqual([{ email: 'New.Person@example.com', role: 'STAFF' }])
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const row = (await within(await screen.findByRole('table', { name: 'Open invitations' })).findAllByRole('row'))[1]
    expect(row).toHaveTextContent('new.person@example.com')
    expect(row).toHaveTextContent('Staff')
    expect(row).toHaveTextContent('Thu, 19 Nov 2026')
  })

  it('validates the email and shows the conflict for a registered address', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies('post', '/admin/invitations')
    await openPage()
    await user.click(screen.getByRole('button', { name: 'Invite user' }))
    const dialog = await screen.findByRole('dialog')

    await user.type(within(dialog).getByLabelText('Email'), 'not-an-email')
    await user.click(within(dialog).getByRole('button', { name: 'Send invitation' }))
    expect(await within(dialog).findByText('Please enter a valid email address.')).toBeInTheDocument()
    expect(bodies).toHaveLength(0)

    await user.clear(within(dialog).getByLabelText('Email'))
    await user.type(within(dialog).getByLabelText('Email'), 'ADMIN@example.com')
    await user.click(within(dialog).getByRole('button', { name: 'Send invitation' }))
    expect(await within(dialog).findByText('A user with this email address already exists.')).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('revokes an open invitation after confirmation', async () => {
    const user = userEvent.setup()
    seedInvitation({ email: 'one@example.com' })
    seedInvitation({ email: 'two@example.com', role: 'ADMIN' })
    let deletes = 0
    server.use(http.delete(`${API}/admin/invitations/:id`, () => { deletes++ }))
    await openPage()
    const rows = () => within(invitationTable()).getAllByRole('row').slice(1)
    expect(rows()).toHaveLength(2)

    await user.click(screen.getByRole('button', { name: 'Revoke invitation for one@example.com' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Revoke this invitation?')
    expect(deletes).toBe(0)
    await user.click(within(dialog).getByRole('button', { name: 'Revoke invitation' }))

    expect(await screen.findByText('The invitation for one@example.com was revoked.')).toBeInTheDocument()
    expect(deletes).toBe(1)
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('two@example.com')
  })

  it('shows the error state and recovers on Retry', async () => {
    let fail = true
    server.use(http.get(`${API}/admin/users`, () => (fail ? HttpResponse.text('boom', { status: 500 }) : undefined)))
    renderApp('/admin/users')
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    fail = false
    await user_retry()
    expect(await screen.findAllByRole('table')).not.toHaveLength(0)
  })

  it('shows access denied for non-admins', async () => {
    signIn()
    renderApp('/admin/users')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
  })
})

async function user_retry() {
  await userEvent.click(screen.getAllByRole('button', { name: 'Retry' })[0])
}
