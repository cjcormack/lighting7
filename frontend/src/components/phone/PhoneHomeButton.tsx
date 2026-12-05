import { Link } from 'react-router'
import { ChevronLeft } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

/** *‹ Home*, the top-left control of every phone view but Phone home. */
export function PhoneHomeButton({ to, className }: { to: string; className?: string }) {
  return (
    <Button asChild variant="ghost" size="sm" className={cn('-ml-2 shrink-0 gap-0.5 px-2', className)}>
      <Link to={to} data-phone-home-link="">
        <ChevronLeft className="size-4" />
        Home
      </Link>
    </Button>
  )
}
