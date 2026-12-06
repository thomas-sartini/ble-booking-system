import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { describe, expect, it } from 'vitest'
import { getUser, seedInvitation, seedUser } from '../mocks/accountStore'
import { server } from '../mocks/server'
import { API, renderApp } from '../test/utils'

async function fill(user: ReturnType<typeof userEvent.setup>, values: Partial<Record<string, string>> = {}) {
  const v = { username: 'newbie', first: 'Nina', last: 'Newbie', password: 'correct-horse-battery', confirm: 'correct-horse-battery', ...values }
  await user.type(screen.getByLabelText('Username'), v.username)
  await user.type(screen.getByLabelText('First name'), v.first)
  await user.type(screen.getByLabelText('Last name'), v.last)
  await user.type(screen.getByLabelText('Password'), v.password)
  await user.type(screen.getByLabelText('Repeat password'), v.confirm)
}

describe('RegisterPage', () => {
  it('shows email and role of the invitation without a login and creates the account', async () => {
    const user = userEvent.setup()
    seedInvitation({ email: 'nina@example.com', role: 'STAFF', token: 'good-token' })
    const bodies: unknown[] = []
    server.use(http.post(`${API}/invitations/:token/accept`, async ({ request }) => { bodies.push(await request.clone().json()) }))
    renderApp('/register?token=good-token')

    expect(await screen.findByRole('heading', { name: 'Create your account' })).toBeInTheDocument()
    expect(screen.getByLabelText('Email')).toHaveValue('nina@example.com')
    expect(screen.getByLabelText('Email')).toHaveAttribute('readonly')
    expect(screen.getByText('Staff')).toBeInTheDocument()

    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Create account' }))

    expect(await screen.findByRole('heading', { name: 'Account created' })).toBeInTheDocument()
    expect(bodies).toEqual([{ username: 'newbie', firstName: 'Nina', lastName: 'Newbie', password: 'correct-horse-battery' }])
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/login')
    expect(getUser(2)).toMatchObject({ email: 'nina@example.com', role: 'STAFF', status: 'ACTIVE' })
  })

  it.each([
    ['an unknown token', '/register?token=nope'],
    ['no token', '/register'],
  ])('shows that the link is invalid for %s', async (_name, route) => {
    renderApp(route)
    expect(await screen.findByRole('heading', { name: 'Invitation not valid' })).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent('invalid, expired or has already been used')
    expect(screen.queryByLabelText('Username')).not.toBeInTheDocument()
  })

  it('checks password length and match before sending anything', async () => {
    const user = userEvent.setup()
    seedInvitation({ email: 'nina@example.com', token: 'good-token' })
    let posts = 0
    server.use(http.post(`${API}/invitations/:token/accept`, () => { posts++ }))
    renderApp('/register?token=good-token')
    await screen.findByLabelText('Username')

    await fill(user, { password: 'short', confirm: 'short' })
    await user.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('at least 10 characters')

    await user.clear(screen.getByLabelText('Password'))
    await user.clear(screen.getByLabelText('Repeat password'))
    await user.type(screen.getByLabelText('Password'), 'correct-horse-battery')
    await user.type(screen.getByLabelText('Repeat password'), 'something-different')
    await user.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The passwords do not match.')
    expect(posts).toBe(0)
  })

  it('shows the conflict for a taken username and keeps the form', async () => {
    const user = userEvent.setup()
    seedUser({ firstName: 'Taken', lastName: 'Person', username: 'newbie' })
    seedInvitation({ email: 'nina@example.com', token: 'good-token' })
    renderApp('/register?token=good-token')
    await screen.findByLabelText('Username')
    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This username is already taken.')
    expect(screen.getByLabelText('Username')).toHaveValue('newbie')
  })

  it('shows the invalid-link message when the invitation was used in the meantime', async () => {
    const user = userEvent.setup()
    seedInvitation({ email: 'nina@example.com', token: 'good-token' })
    renderApp('/register?token=good-token')
    await screen.findByLabelText('Username')
    server.use(http.post(`${API}/invitations/:token/accept`, () => new Response(
      JSON.stringify({ code: 'INVITATION_INVALID', detail: 'gone' }), { status: 410, headers: { 'Content-Type': 'application/problem+json' } },
    )))
    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Create account' }))
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('invalid, expired or has already been used'))
  })
})
