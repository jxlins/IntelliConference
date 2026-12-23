import { onBeforeUnmount, ref } from 'vue'

export function useCompactTable() {
  const media = window.matchMedia('(max-width:760px)')
  const compact = ref(media.matches)
  function update() { compact.value = media.matches }
  media.addEventListener('change', update)
  onBeforeUnmount(() => media.removeEventListener('change', update))
  return compact
}

export function matches(query:string, ...fields:unknown[]) {
  const content = fields.join(' ').toLowerCase()
  return query.trim().toLowerCase().split(/\s+/).every(word => content.includes(word))
}
