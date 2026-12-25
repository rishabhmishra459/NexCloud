import { zodResolver } from '@hookform/resolvers/zod'
import { useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate } from 'react-router-dom'
import { z } from 'zod'
import { Logo } from '../components/ui'
import { api, errorText } from '../services/api'

const email = z.email('Enter a valid email')
const newPassword = z.string().min(12, 'At least 12 characters')
const field = {
  email: { label: 'Email', type: 'email', auto: 'email' },
  displayName: { label: 'Name', type: 'text', auto: 'name' },
  password: { label: 'Password', type: 'password', auto: 'current-password' },
}
type Name = keyof typeof field
type Values = Partial<Record<Name, string>>

const Shell = ({ title, children }: { title: string; children: ReactNode }) => (
  <main className="grid min-h-screen place-items-center p-4">
    <div className="card w-full max-w-sm space-y-4"><Logo /><h1 className="text-lg font-semibold">{title}</h1>{children}</div>
  </main>
)

function Form({ title, fields, schema, submit, button, children }: {
  title: string; fields: Name[]; schema: z.ZodType<Values, Values>; button: string
  submit: (v: Values) => Promise<string | void>; children?: ReactNode
}) {
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const { register, handleSubmit, formState } = useForm<Values>({ resolver: zodResolver(schema) })
  return (
    <Shell title={title}>
      {message ? <p role="status" className="text-sm">{message}</p> : (
        <form className="space-y-3" noValidate onSubmit={handleSubmit(async v => {
          setError('')
          try { setMessage((await submit(v)) ?? '') } catch (e) { setError(errorText(e)) }
        })}>
          {fields.map(f => (
            <label key={f} className="block text-sm">{field[f].label}
              <input className="input mt-1" type={field[f].type} autoComplete={field[f].auto} {...register(f)} />
              {formState.errors[f] && <span className="text-red-600">{formState.errors[f]?.message}</span>}
            </label>))}
          {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
          <button className="btn w-full" disabled={formState.isSubmitting}>{button}</button>
        </form>)}
      <div className="flex justify-between text-sm text-blue-700 dark:text-cyan-400">{children}</div>
    </Shell>
  )
}

/** One-time tokens arrive in the URL fragment, which is never sent to a server. */
const hashToken = () => new URLSearchParams(window.location.hash.slice(1)).get('token') ?? ''

export function Login() {
  const nav = useNavigate()
  const client = useQueryClient()
  return (
    <Form title="Sign in" button="Sign in" fields={['email', 'password']} schema={z.object({ email, password: z.string().min(1, 'Required') })}
      submit={async v => { await api.post('/auth/login', v); client.clear(); nav('/') }}>
      <Link to="/register">Create account</Link><Link to="/forgot-password">Forgot password?</Link>
    </Form>
  )
}

export const Register = () => (
  <Form title="Create your account" button="Register" fields={['email', 'displayName', 'password']}
    schema={z.object({ email, displayName: z.string().min(1, 'Required').max(100), password: newPassword })}
    submit={async v => (await api.post('/auth/register', v)).data.message}>
    <Link to="/login">Back to sign in</Link>
  </Form>
)

export const Forgot = () => (
  <Form title="Reset your password" button="Send reset link" fields={['email']} schema={z.object({ email })}
    submit={async v => (await api.post('/auth/forgot-password', v)).data.message}>
    <Link to="/login">Back to sign in</Link>
  </Form>
)

export function Reset() {
  const [token] = useState(hashToken)
  return (
    <Form title="Choose a new password" button="Save password" fields={['password']} schema={z.object({ password: newPassword })}
      submit={async v => { await api.post('/auth/reset-password', { token, password: v.password }); return 'Password changed. You can sign in now.' }}>
      <Link to="/login">Back to sign in</Link>
    </Form>
  )
}

export function Verify() {
  const [token] = useState(hashToken)
  return (
    <Form title="Verify your email" button="Verify" fields={[]} schema={z.object({})}
      submit={async () => { await api.post('/auth/verify-email', { token }); return 'Email verified. You can sign in now.' }}>
      <Link to="/login">Go to sign in</Link>
    </Form>
  )
}
