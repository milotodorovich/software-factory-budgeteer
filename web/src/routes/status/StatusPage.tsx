import { ApiError } from '@/api/client'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { useHealth } from './useHealth'

function StatusLine({ label, ok, detail }: { label: string; ok: boolean; detail?: string }) {
  return (
    <li className="flex items-center justify-between gap-4">
      <span>
        {label}: {ok ? 'OK' : 'error'}
      </span>
      <Badge variant={ok ? 'secondary' : 'destructive'}>{ok ? 'OK' : (detail ?? 'error')}</Badge>
    </li>
  )
}

function HealthStatus() {
  const { isPending, isError, error, refetch, isFetching } = useHealth()

  if (isPending) {
    return (
      <p role="status" className="text-muted-foreground">
        Checking the API…
      </p>
    )
  }

  if (isError) {
    // A 503 comes from the API itself: the API is up, the database is not.
    if (error instanceof ApiError && error.status === 503) {
      return (
        <ul className="space-y-2">
          <StatusLine label="API" ok />
          <StatusLine label="Database" ok={false} detail={error.message} />
        </ul>
      )
    }
    return (
      <div role="alert" className="space-y-3">
        <p className="font-medium text-destructive">Cannot reach the API.</p>
        <p className="text-sm text-muted-foreground">
          {error instanceof ApiError && error.status !== null
            ? `It answered with an unexpected error (${error.message}).`
            : 'Check that it is running.'}
        </p>
        <Button variant="outline" size="sm" onClick={() => refetch()} disabled={isFetching}>
          Try again
        </Button>
      </div>
    )
  }

  return (
    <ul className="space-y-2">
      <StatusLine label="API" ok />
      <StatusLine label="Database" ok />
    </ul>
  )
}

export function StatusPage() {
  return (
    <Card className="mx-auto max-w-md">
      <CardHeader>
        <CardTitle>Status</CardTitle>
        <CardDescription>Whether Budgeteer's API and database are working.</CardDescription>
      </CardHeader>
      <CardContent>
        <HealthStatus />
      </CardContent>
    </Card>
  )
}
