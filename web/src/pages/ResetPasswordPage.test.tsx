import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { describe, expect, it } from 'vitest'
import { seedResetToken } from '../mocks/accountStore'
import { server } from '../mocks/server'
import { API, renderApp } from '../test/utils'

describe('Login → forgot password', () => {
  it('links from the login page to the reset page', async () => {
    renderApp('/login')
    const link = await screen.findByRole('link', { name: 'Forgot password?' })
    expect(link).toHaveAttribute('href', '/reset-password')
    await userEvent.click(link)
    expect(await screen.findByRole('heading', { name: 'Forgot your password?' })).toBeInTheDocument()
  })
})

describe('ResetPasswordPage without a token', () => {
  it('asks for the email and always says that a mail may be on its way', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.use(http.post(`${API}/auth/password-reset`, async ({ request }) => { bodies.push(await request.clone().json()) }))
    renderApp('/reset-password')

    await user.type(await screen.findByLabelText('Email'), ' someone@example.com ')
    await user.click(screen.getByRole('button', { name: 'Send reset link' }))

    expect(await screen.findByRole('heading', { name: 'Check your email' })).toBeInTheDocument()
    expect(screen.getByRole('status')).toHaveTextContent('If this address is registered')
    expect(bodies).toEqual([{ email: 'someone@example.com' }])
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveAttribute('href', '/login')
  })

  it('does not send an empty email', async () => {
    const user = userEvent.setup()
    let posts = 0
    server.use(http.post(`${API}/auth/password-reset`, () => { posts++ }))
    renderApp('/reset-password')
    await user.click(await screen.findByRole('button', { name: 'Send reset link' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Please enter your email address.')
    expect(posts).toBe(0)
  })
})

describe('ResetPasswordPage with a token', () => {
  it('sets the new password and points to the login', async () => {
    const user = userEvent.setup()
    seedResetToken('good-token')
    const bodies: unknown[] = []
    server.use(http.post(`${API}/auth/password-reset/:token`, async ({ request }) => { bodies.push(await request.clone().json()) }))
    renderApp('/reset-password?token=good-token')

    await user.type(await screen.findByLabelText('New password'), 'brand-new-password')
    await user.type(screen.getByLabelText('Repeat password'), 'brand-new-password')
    await user.click(screen.getByRole('button', { name: 'Set password' }))

    expect(await screen.findByRole('heading', { name: 'Password changed' })).toBeInTheDocument()
    expect(bodies).toEqual([{ password: 'brand-new-password' }])
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/login')
  })

  it('checks password length and match before sending anything', async () => {
    const user = userEvent.setup()
    let posts = 0
    server.use(http.post(`${API}/auth/password-reset/:token`, () => { posts++ }))
    renderApp('/reset-password?token=any')

    await user.type(await screen.findByLabelText('New password'), 'short')
    await user.type(screen.getByLabelText('Repeat password'), 'short')
    await user.click(screen.getByRole('button', { name: 'Set password' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('at least 10 characters')

    await user.clear(screen.getByLabelText('New password'))
    await user.type(screen.getByLabelText('New password'), 'long-enough-password')
    await user.click(screen.getByRole('button', { name: 'Set password' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The passwords do not match.')
    expect(posts).toBe(0)
  })

  it('shows that the link is invalid and offers a new one', async () => {
    const user = userEvent.setup()
    renderApp('/reset-password?token=expired')
    await user.type(await screen.findByLabelText('New password'), 'brand-new-password')
    await user.type(screen.getByLabelText('Repeat password'), 'brand-new-password')
    await user.click(screen.getByRole('button', { name: 'Set password' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('invalid, expired or has already been used')
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Request a new link' })).toHaveAttribute('href', '/reset-password')
  })
})
