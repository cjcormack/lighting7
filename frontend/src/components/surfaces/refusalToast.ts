import { toast } from "sonner"

/** Toasts the desk's reason for an HTTP 4xx refusal, or `fallback` for any other failure. */
export function toastRefusal(e: unknown, fallback: string) {
  toast.error(refusalReason(e) ?? fallback)
}

function refusalReason(e: unknown): string | null {
  if (e === null || typeof e !== "object") return null
  const { status, data } = e as { status?: unknown; data?: unknown }
  if (typeof status !== "number" || status < 400 || status > 499) return null
  if (data === null || typeof data !== "object") return null
  const message = (data as { error?: unknown }).error
  return typeof message === "string" && message.trim() ? message.trim() : null
}
