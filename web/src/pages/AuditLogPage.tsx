import { useState, type FormEvent } from 'react';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { FilterField, Pagination } from '@/components/AdminList';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { dateRange, selectClass } from '@/utils/adminFilters';
import { adminService } from '@/services/adminService';
import type { AuditLogEntry, AuditLogFilter, AuditOutcome } from '@/services/types';
import { formatInstant } from '@/utils/week';

const OUTCOME: Record<AuditOutcome, { label: string; variant: 'success' | 'danger' | 'warning' | 'info' }> = {
    SUCCESS: { label: 'Success', variant: 'success' },
    FAILURE: { label: 'Failure', variant: 'danger' },
    SECURITY: { label: 'Security', variant: 'danger' },
    WARNING: { label: 'Warning', variant: 'warning' },
};
const OUTCOMES = Object.keys(OUTCOME) as AuditOutcome[];

interface Draft {
    action: string;
    outcome: '' | AuditOutcome;
    actorId: string;
    from: string;
    to: string;
}
const EMPTY: Draft = { action: '', outcome: '', actorId: '', from: '', to: '' };

function Actor({ entry }: { entry: AuditLogEntry }) {
    if (entry.actorId === null) return <span className="text-muted-foreground">System</span>;
    return (
        <>
            <span className="font-medium">{entry.actorUsername ?? 'Deleted user'}</span>
            <span className="block text-xs text-muted-foreground tabular-nums">User #{entry.actorId}</span>
        </>
    );
}

/** Key-value details as a compact list; values that are objects are shown as JSON. */
function Details({ details }: { details: Record<string, unknown> }) {
    const keys = Object.keys(details);
    if (keys.length === 0) return <span className="text-muted-foreground">—</span>;
    return (
        <dl className="grid grid-cols-[auto_1fr] gap-x-2 text-xs">
            {keys.map((k) => {
                const v = details[k];
                return (
                    <div key={k} className="contents">
                        <dt className="text-muted-foreground">{k}</dt>
                        <dd className="break-all"><code>{typeof v === 'string' ? v : JSON.stringify(v)}</code></dd>
                    </div>
                );
            })}
        </dl>
    );
}

/** Admin → Audit log (FR-07.04): read-only, newest first, with filters and pages. */
export function AuditLogPage() {
    const [draft, setDraft] = useState<Draft>(EMPTY);
    const [filter, setFilter] = useState<AuditLogFilter>({});
    const [page, setPage] = useState(0);
    const [formError, setFormError] = useState<string | null>(null);
    const { state, reload } = useLoad(
        (signal) => adminService.listAuditLog(filter, page, signal),
        JSON.stringify({ filter, page }),
    );

    const set = (key: keyof Draft) => (e: { target: { value: string } }) => setDraft((d) => ({ ...d, [key]: e.target.value }));

    const apply = (e: FormEvent) => {
        e.preventDefault();
        const range = dateRange(draft.from, draft.to);
        if ('error' in range) {
            setFormError(range.error);
            return;
        }
        const actorId = draft.actorId.trim();
        if (actorId && !/^\d+$/.test(actorId)) {
            setFormError('Actor ID must be a number.');
            return;
        }
        setFormError(null);
        setFilter({
            action: draft.action.trim().toUpperCase() || undefined,
            outcome: draft.outcome || undefined,
            actorId: actorId ? Number(actorId) : undefined,
            ...range,
        });
        setPage(0);
    };

    const filtered = Object.values(filter).some((v) => v !== undefined);
    const reset = () => {
        setDraft(EMPTY);
        setFilter({});
        setFormError(null);
        setPage(0);
    };

    return (
        <>
            <PageHeader
                title="Audit log"
                subtitle="Security-relevant events of the whole system. Entries cannot be changed or deleted."
            />
            <form onSubmit={apply} aria-label="Filter audit log" className="mb-5 rounded-xl border bg-card p-4 shadow-xs">
                <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
                    <FilterField id="audit-action" label="Action">
                        <Input id="audit-action" placeholder="e.g. TERMINAL_REGISTERED" value={draft.action} onChange={set('action')} />
                    </FilterField>
                    <FilterField id="audit-outcome" label="Outcome">
                        <select id="audit-outcome" className={selectClass} value={draft.outcome} onChange={set('outcome')}>
                            <option value="">Any outcome</option>
                            {OUTCOMES.map((o) => <option key={o} value={o}>{OUTCOME[o].label}</option>)}
                        </select>
                    </FilterField>
                    <FilterField id="audit-actor" label="Actor ID">
                        <Input id="audit-actor" inputMode="numeric" value={draft.actorId} onChange={set('actorId')} />
                    </FilterField>
                    <FilterField id="audit-from" label="From">
                        <Input id="audit-from" type="date" value={draft.from} onChange={set('from')} />
                    </FilterField>
                    <FilterField id="audit-to" label="To">
                        <Input id="audit-to" type="date" value={draft.to} onChange={set('to')} />
                    </FilterField>
                </div>
                {formError && <p role="alert" className="mt-3 text-sm text-destructive">{formError}</p>}
                <div className="mt-4 flex gap-2">
                    <Button type="submit">Apply filters</Button>
                    <Button type="button" variant="ghost" onClick={reset}>Reset</Button>
                </div>
            </form>

            {state.status === 'loading' && <LoadingView label="Loading audit log…" rows={3} />}
            {state.status === 'error' && (
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            )}
            {state.status === 'ready' && state.data.items.length === 0 && (
                <EmptyView
                    message="No audit entries"
                    text={filtered ? 'No entry matches these filters.' : 'Security-relevant events will show up here.'}
                    action={filtered ? { label: 'Reset filters', onClick: reset } : undefined}
                />
            )}
            {state.status === 'ready' && state.data.items.length > 0 && (
                <>
                    <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                        <Table>
                            <TableHeader className="bg-muted/60">
                                <TableRow>
                                    <TableHead className="px-4">Time</TableHead>
                                    <TableHead>Actor</TableHead>
                                    <TableHead>Action</TableHead>
                                    <TableHead>Target</TableHead>
                                    <TableHead>Outcome</TableHead>
                                    <TableHead className="px-4">Details</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {state.data.items.map((e) => (
                                    <TableRow key={e.id} className="h-14 align-top">
                                        <TableCell className="px-4">{formatInstant(e.timestamp)}</TableCell>
                                        <TableCell><Actor entry={e} /></TableCell>
                                        <TableCell><code className="text-xs">{e.action}</code></TableCell>
                                        <TableCell className="tabular-nums">
                                            {e.targetEntity}{e.targetId !== null && ` #${e.targetId}`}
                                        </TableCell>
                                        <TableCell>
                                            <Badge variant={OUTCOME[e.outcome]?.variant ?? 'info'}>{OUTCOME[e.outcome]?.label ?? e.outcome}</Badge>
                                        </TableCell>
                                        <TableCell className="max-w-sm px-4 whitespace-normal"><Details details={e.details} /></TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                    <Pagination page={page} size={state.data.size} total={state.data.total} noun={['entry', 'entries']} onPage={setPage} />
                </>
            )}
        </>
    );
}
