import type { Invoice, InvoiceStatus } from '@/services/types'

export const INVOICE_STATUS: Record<InvoiceStatus, string> = {
  DUE: 'Open',
  PENDING: 'Pending',
  PAID: 'Paid',
}

function partsDate(date: Date, withTime = false) {
  const parts = new Intl.DateTimeFormat('de-CH', {
    day: '2-digit', month: '2-digit', year: 'numeric',
    ...(withTime ? { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' as const } : {}),
    timeZone: 'Europe/Zurich',
  }).formatToParts(date)
  const get = (type: string) => parts.find((part) => part.type === type)?.value ?? ''
  const day = `${get('day')}.${get('month')}.${get('year')}`
  return withTime ? `${day} ${get('hour')}:${get('minute')}` : day
}

export function invoiceDate(value: string | null | undefined): string {
  if (!value) return '—'
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const [year, month, day] = value.split('-')
    return `${day}.${month}.${year}`
  }
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : partsDate(date)
}

export function invoiceDateTime(value: string | null | undefined): string {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : partsDate(date, true)
}

function todayInZurich(now = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    year: 'numeric', month: '2-digit', day: '2-digit', timeZone: 'Europe/Zurich',
  }).formatToParts(now)
  const get = (type: string) => parts.find((part) => part.type === type)?.value ?? ''
  return `${get('year')}-${get('month')}-${get('day')}`
}

export function isOverdue(invoice: Pick<Invoice, 'status' | 'dueDate'>, now = new Date()): boolean {
  return invoice.status === 'DUE' && invoice.dueDate < todayInZurich(now)
}

export function invoiceAmount(value: string): string {
  const amount = Number(value)
  return Number.isFinite(amount) ? amount.toFixed(2) : value
}
