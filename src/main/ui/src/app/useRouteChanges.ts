import { useEffect, type RefObject } from 'react'
import { areaFor, routeFromHash } from '../lib/navigation'
import type { Ticket } from '../lib/staff'

export const readRoute = () => routeFromHash(location.hash || '#home')

type RouteContext = {
  brand: string
  preferredBrand: string
  ticket: string
  place: ReturnType<typeof readRoute>
  firstReleaseRequests: Ticket[]
  dirty: RefObject<boolean>
  setOpen: (open: boolean) => void
  setPlace: (place: ReturnType<typeof readRoute>) => void
  refresh: () => void
}
export function useRouteChanges({
  brand,
  preferredBrand,
  ticket,
  place,
  firstReleaseRequests,
  dirty,
  setOpen,
  setPlace,
  refresh,
}: RouteContext) {
  useEffect(() => {
    const navigate = (event: HashChangeEvent) => {
      const destination = readRoute()
      const targetBrand = destination.brand || preferredBrand
      const implicit = targetBrand === place.brand ? firstReleaseRequests : []
      const targetTicket = destination.request || (implicit.length === 1 ? implicit[0].id : '')
      if (
        dirty.current &&
        (areaFor(destination.page) !== 'policy' || targetBrand !== brand || ticket !== targetTicket)
      ) {
        if (!confirm('Your latest changes are still unsaved. Leave this workspace?')) {
          history.replaceState(null, '', event.oldURL)
          return
        }
        dirty.current = false
      }
      setOpen(false)
      setPlace(destination)
      if (areaFor(destination.page) === 'brands') refresh()
      document.querySelector('.viewport')?.scrollTo(0, 0)
    }
    window.addEventListener('hashchange', navigate)
    return () => window.removeEventListener('hashchange', navigate)
  }, [brand, preferredBrand, ticket, place.brand, firstReleaseRequests, dirty, setOpen, setPlace, refresh])
}
