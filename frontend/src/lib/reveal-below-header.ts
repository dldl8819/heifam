// The space left between the site's sticky header and what is brought into view.
const GAP_PX = 16

function prefersReducedMotion(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

/**
 * Scrolls the page so the element starts just below the site's sticky header (marked
 * data-site-header; its height changes with the width), smoothly unless the reader asks for less
 * motion, and moves keyboard focus there without a second jump. The element needs tabIndex -1.
 */
export function revealBelowSiteHeader(element: HTMLElement) {
  const header = document.querySelector<HTMLElement>('[data-site-header]')
  const headerHeight = header ? header.getBoundingClientRect().height : 0
  const top = element.getBoundingClientRect().top + window.scrollY - headerHeight - GAP_PX
  window.scrollTo({ top: Math.max(0, top), behavior: prefersReducedMotion() ? 'auto' : 'smooth' })
  element.focus({ preventScroll: true })
}
