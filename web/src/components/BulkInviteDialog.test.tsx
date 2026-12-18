import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedInvitation, seedUser } from '../mocks/accountStore'
import { adminUser } from '../mocks/fixtures'
import { problem } from '../mocks/handlers'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

const csv = (content: string, name = 'people.csv') => new File([content], name, { type: 'text/csv' })

async function openDialog() {
  const user = userEvent.setup()
  renderApp('/admin/users')
  await screen.findByRole('heading', { name: 'Users' })
  await user.click(await screen.findByRole('button', { name: 'Import CSV' }))
  const dialog = await screen.findByRole('dialog', { name: 'Invite users from a CSV file' })
  return { user, dialog }
}

/** Records the body of every bulk request; the default handler still answers. */
function recordBulk() {
  const bodies: unknown[] = []
  server.use(http.post(`${API}/admin/invitations/bulk`, async ({ request }) => { bodies.push(await request.clone().json()) }))
  return bodies
}

describe('BulkInviteDialog', () => {
  it('shows what is in the file before anything is sent, and skips the rows with a problem', async () => {
    const bodies = recordBulk()
    const { user, dialog } = await openDialog()
    expect(within(dialog).getByRole('button', { name: 'Send invitations' })).toBeDisabled()

    await user.upload(within(dialog).getByLabelText('CSV file'), csv(
      'email;role\nanna@example.com;student\nnot-an-email;staff\nben@example.com;WIZARD\nANNA@example.com;staff\ncara@example.com;',
    ))

    expect(await within(dialog).findByText(/2 of 5 rows ready, 3 with a problem will be skipped/)).toBeInTheDocument()
    const rows = within(within(dialog).getByRole('table', { name: 'Rows of the file' })).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(5)
    expect(rows[0]).toHaveTextContent('anna@example.com')
    expect(rows[0]).toHaveTextContent('Student')
    expect(rows[0]).toHaveTextContent('Ready')
    expect(rows[1]).toHaveTextContent('Skipped')
    expect(rows[1]).toHaveTextContent('The email address is not valid.')
    expect(rows[2]).toHaveTextContent('Unknown role "WIZARD". Use STUDENT, STAFF or ADMIN.')
    expect(rows[3]).toHaveTextContent('This address is in an earlier row.')
    expect(rows[4]).toHaveTextContent('Student') // no role: the default role
    expect(within(dialog).getByRole('button', { name: 'Send 2 invitations' })).toBeEnabled()
    expect(bodies).toHaveLength(0)
  })

  it('uses the chosen role for rows without one', async () => {
    const { user, dialog } = await openDialog()
    await user.upload(within(dialog).getByLabelText('CSV file'), csv('email\na@example.com\nb@example.com'))
    await user.selectOptions(within(dialog).getByLabelText('Role for rows without a role'), 'STAFF')

    const rows = within(within(dialog).getByRole('table', { name: 'Rows of the file' })).getAllByRole('row').slice(1)
    expect(rows[0]).toHaveTextContent('Staff')
    expect(rows[1]).toHaveTextContent('Staff')
  })

  it('sends the rows that are ready, shows the result of every row and reloads the open invitations', async () => {
    const bodies = recordBulk()
    seedUser({ firstName: 'Taken', lastName: 'User', email: 'taken@example.com' })
    const { user, dialog } = await openDialog()
    expect(screen.getByText('No open invitations')).toBeInTheDocument()

    await user.upload(within(dialog).getByLabelText('CSV file'),
      csv('email,role\nanna@example.com,STUDENT\nbad,STUDENT\ntaken@example.com,STAFF\nben@example.com,admin'))
    await user.click(within(dialog).getByRole('button', { name: 'Send 3 invitations' }))

    expect(await within(dialog).findByText(/2 invitations sent/)).toBeInTheDocument()
    expect(bodies).toEqual([{ invitations: [
      { email: 'anna@example.com', role: 'STUDENT' },
      { email: 'taken@example.com', role: 'STAFF' },
      { email: 'ben@example.com', role: 'ADMIN' },
    ] }])
    expect(within(dialog).getByText(/1 not sent/)).toBeInTheDocument()
    const result = within(within(dialog).getByRole('table', { name: 'Result per row' })).getAllByRole('row').slice(1)
    expect(result).toHaveLength(3)
    expect(result[0]).toHaveTextContent('Invited')
    expect(result[1]).toHaveTextContent('Already registered')
    expect(result[1]).toHaveTextContent('A user with this email address already exists.')
    expect(result[2]).toHaveTextContent('Invited')

    await user.click(within(dialog).getByRole('button', { name: 'Done' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const open = await screen.findByRole('table', { name: 'Open invitations' })
    expect(within(open).getAllByRole('row').slice(1)).toHaveLength(2)
    expect(open).toHaveTextContent('anna@example.com')
    expect(open).toHaveTextContent('ben@example.com')
  })

  it('refuses a file without rows, an empty one and one that is too large', async () => {
    const { user, dialog } = await openDialog()
    const input = within(dialog).getByLabelText('CSV file')

    await user.upload(input, csv('email,role\n'))
    expect(await within(dialog).findByText('The file has no rows. Use one row per person: email, role.')).toBeInTheDocument()
    expect(within(dialog).queryByRole('table')).not.toBeInTheDocument()

    await user.upload(input, csv('a@example.com\n'.repeat(1) + 'x'.repeat(256 * 1024)))
    expect(await within(dialog).findByText('The file is larger than 256 kB.')).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: 'Send invitations' })).toBeDisabled()
  })

  it('does not send a file with more than 200 rows', async () => {
    const bodies = recordBulk()
    const { user, dialog } = await openDialog()
    const rows = Array.from({ length: 201 }, (_, i) => `user${i}@example.com`).join('\n')
    await user.upload(within(dialog).getByLabelText('CSV file'), csv(`email\n${rows}`))

    expect(await within(dialog).findByText(/The file has 201 rows, at most 200 are possible at once/)).toBeInTheDocument()
    expect(within(dialog).queryByRole('table')).not.toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: 'Send invitations' })).toBeDisabled()
    expect(bodies).toHaveLength(0)
  })

  it('keeps the preview and shows the error if the request fails, so the admin can try again', async () => {
    server.use(http.post(`${API}/admin/invitations/bulk`, () => problem(403, 'FORBIDDEN', 'no', '/admin/invitations/bulk')))
    const { user, dialog } = await openDialog()
    await user.upload(within(dialog).getByLabelText('CSV file'), csv('a@example.com'))
    await user.click(within(dialog).getByRole('button', { name: 'Send 1 invitation' }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('only available to administrators')
    expect(within(dialog).getByRole('table', { name: 'Rows of the file' })).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: 'Send 1 invitation' })).toBeEnabled()
  })

  it('offers a template and closes with Cancel without sending', async () => {
    const bodies = recordBulk()
    seedInvitation({ email: 'before@example.com' })
    const { user, dialog } = await openDialog()
    const link = within(dialog).getByRole('link', { name: 'Download a template' })
    expect(link).toHaveAttribute('download', 'invitations-template.csv')
    expect(decodeURIComponent(link.getAttribute('href') ?? '')).toContain('email,role\nanna.muster@example.com,STUDENT')

    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(bodies).toHaveLength(0)
  })

  it('sends a mocked answer through unchanged', async () => {
    server.use(http.post(`${API}/admin/invitations/bulk`, () => HttpResponse.json({
      created: 0, failed: 1, rows: [{ position: 1, email: 'a@example.com', role: 'STUDENT', status: 'INVALID', message: 'Nope.' }],
    })))
    const { user, dialog } = await openDialog()
    await user.upload(within(dialog).getByLabelText('CSV file'), csv('a@example.com'))
    await user.click(within(dialog).getByRole('button', { name: 'Send 1 invitation' }))
    expect(await within(dialog).findByText(/0 invitations sent/)).toBeInTheDocument()
    expect(within(dialog).getByText('Nope.')).toBeInTheDocument()
  })
})
