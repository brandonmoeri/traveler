import { useState, type FormEvent } from 'react'
import { Navigate } from 'react-router'
import { ErrorMessage } from '../api/ErrorMessage'
import { homeFor, useLogin, useMe } from './session'

export function LoginPage() {
  const me = useMe()
  const login = useLogin()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')

  if (me.data) return <Navigate to={homeFor(me.data.role)} replace />

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    login.mutate({ username: username.trim(), password })
  }

  return (
    <main className="login">
      <form className="login-card" onSubmit={onSubmit}>
        <h1>Traveler</h1>
        <label>
          Username
          <input
            name="username"
            autoComplete="username"
            autoCapitalize="none"
            autoFocus
            required
            value={username}
            onChange={(e) => setUsername(e.target.value)}
          />
        </label>
        <label>
          Password
          <input
            name="password"
            type="password"
            autoComplete="current-password"
            required
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
        </label>
        <ErrorMessage error={login.error} />
        <button type="submit" className="primary" disabled={login.isPending}>
          {login.isPending ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </main>
  )
}
