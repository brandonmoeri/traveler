import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { api } from '../api/client'
import { ApiError, unwrap } from '../api/errors'
import type { components } from '../api/schema'

export type Me = components['schemas']['Me']
export type Role = NonNullable<Me['role']>

export const meKey = ['auth', 'me'] as const

/** Where each role lands after sign-in. Engineers can also open the station screen (decisions.md §6). */
export function homeFor(role: Role | undefined): string {
  return role === 'TECHNICIAN' ? '/station' : '/dashboard'
}

/** The signed-in user, or null when there is no session. */
export function useMe() {
  return useQuery({
    queryKey: meKey,
    queryFn: async (): Promise<Me | null> => {
      try {
        return await unwrap(api.GET('/api/v1/auth/me'))
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) return null
        throw e
      }
    },
    staleTime: Infinity, // changes only through login/logout, or a 401 (see queryClient.ts)
  })
}

export interface Credentials {
  username: string
  password: string
}

export function useLogin() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  return useMutation({
    mutationFn: (body: Credentials) => unwrap(api.POST('/api/v1/auth/login', { body })),
    onSuccess: (me) => {
      queryClient.setQueryData(meKey, me)
      void navigate(homeFor(me.role), { replace: true })
    },
  })
}

export function useLogout() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  return useMutation({
    mutationFn: () => unwrap(api.POST('/api/v1/auth/logout')),
    // Even if the call fails, the screen must not keep showing the previous user.
    onSettled: () => {
      queryClient.clear()
      queryClient.setQueryData(meKey, null)
      void navigate('/login', { replace: true })
    },
  })
}
