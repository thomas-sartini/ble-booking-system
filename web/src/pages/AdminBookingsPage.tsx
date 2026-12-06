import { useState, type FormEvent } from 'react';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { FilterField, Pagination } from '@/components/AdminList';
import { BookingStatusBadge } from '@/components/BookingStatusBadge';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { dateRange, selectClass } from '@/utils/adminFilters';
import { adminService } from '@/services/adminService';
import { resourceService } from '@/services/resourceService';
import type { AdminBooking, AdminBookingFilter, BookingEndReason, BookingStatus, ResourceSummary } from '@/services/types';
import { isoTime, longDateLabel } from '@/utils/week';

const STATUSES: { value: BookingStatus; label: string }[] = [
    { value: 'BOOKED', label: 'Booked' },
    { value: 'CHECKED_IN', label: 'Checked in' },
    { value: 'COMPLETED', label: 'Completed' },
    { value: 'CANCELLED', label: 'Cancelled' },
    { value: 'NO_SHOW', label: 'No show' },
];

const END_REASON: Record<BookingEndReason, string> = {
    CHECK_OUT: 'Checked out',
    AUTO_END: 'Ended by terminal',
    MISSING_CHECKOUT: 'No check-out',
};

interface Draft {
    status: '' | BookingStatus;
    resourceId: string;
    from: string;
    to: string;
}
const EMPTY: Draft = { status: '', resourceId: '', from: '', to: '' };

/** Check-in/out times from the terminal receipts; "—" until checked in. */
function Usage({ b }: { b: AdminBooking }) {
    if (!b.actualStart) return <span className="text-muted-foreground">—</span>;
    return (
        <>
            <span className="tabular-nums">{isoTime(b.actualStart)}–{b.actualEnd ? isoTime(b.actualEnd) : '…'}</span>
            {b.endReason && <span className="block text-xs text-muted-foreground">{END_REASON[b.endReason] ?? b.endReason}</span>}
        </>
    );
}

/** Admin → Bookings (FR-04.05): all users' bookings with filters and pages. Users keep seeing only their own. */
export function AdminBookingsPage() {
    const [draft, setDraft] = useState<Draft>(EMPTY);
    const [filter, setFilter] = useState<AdminBookingFilter>({});
    const [page, setPage] = useState(0);
    const [formError, setFormError] = useState<string | null>(null);
    const { state, reload } = useLoad(
        (signal) => adminService.listBookings(filter, page, signal),
        JSON.stringify({ filter, page }),
    );
    // Resources for the filter. Without them the filter is just missing; the list still works.
    const resources = useLoad((signal) => resourceService.listResources({}, signal), 'admin-bookings-resources');
    const resourceOptions: ResourceSummary[] = resources.state.status === 'ready' ? resources.state.data : [];

    const set = (key: keyof Draft) => (e: { target: { value: string } }) => setDraft((d) => ({ ...d, [key]: e.target.value }));

    const apply = (e: FormEvent) => {
        e.preventDefault();
        const range = dateRange(draft.from, draft.to);
        if ('error' in range) {
            setFormError(range.error);
            return;
        }
        setFormError(null);
        setFilter({
            status: draft.status || undefined,
            resourceId: draft.resourceId ? Number(draft.resourceId) : undefined,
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
            <PageHeader title="Bookings" subtitle="Bookings of all users, latest start first." />
            <form onSubmit={apply} aria-label="Filter bookings" className="mb-5 rounded-xl border bg-card p-4 shadow-xs">
                <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
                    <FilterField id="bookings-status" label="Status">
                        <select id="bookings-status" className={selectClass} value={draft.status} onChange={set('status')}>
                            <option value="">Any status</option>
                            {STATUSES.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
                        </select>
                    </FilterField>
                    <FilterField id="bookings-resource" label="Resource">
                        <select id="bookings-resource" className={selectClass} value={draft.resourceId} onChange={set('resourceId')}>
                            <option value="">Any resource</option>
                            {resourceOptions.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
                        </select>
                    </FilterField>
                    <FilterField id="bookings-from" label="From">
                        <Input id="bookings-from" type="date" value={draft.from} onChange={set('from')} />
                    </FilterField>
                    <FilterField id="bookings-to" label="To">
                        <Input id="bookings-to" type="date" value={draft.to} onChange={set('to')} />
                    </FilterField>
                </div>
                {formError && <p role="alert" className="mt-3 text-sm text-destructive">{formError}</p>}
                <div className="mt-4 flex gap-2">
                    <Button type="submit">Apply filters</Button>
                    <Button type="button" variant="ghost" onClick={reset}>Reset</Button>
                </div>
            </form>

            {state.status === 'loading' && <LoadingView label="Loading bookings…" rows={3} />}
            {state.status === 'error' && (
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            )}
            {state.status === 'ready' && state.data.items.length === 0 && (
                <EmptyView
                    message="No bookings found"
                    icon="calendar"
                    text={filtered ? 'No booking matches these filters.' : 'Bookings of all users will show up here.'}
                    action={filtered ? { label: 'Reset filters', onClick: reset } : undefined}
                />
            )}
            {state.status === 'ready' && state.data.items.length > 0 && (
                <>
                    <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                        <Table>
                            <TableHeader className="bg-muted/60">
                                <TableRow>
                                    <TableHead className="px-4">Booking</TableHead>
                                    <TableHead>Owner</TableHead>
                                    <TableHead>Resource</TableHead>
                                    <TableHead>Time</TableHead>
                                    <TableHead>Status</TableHead>
                                    <TableHead>Actual use</TableHead>
                                    <TableHead className="px-4 text-right">Price</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {state.data.items.map((b) => (
                                    <TableRow key={b.id} className="h-14">
                                        <TableCell className="px-4 text-muted-foreground tabular-nums">#{b.id}</TableCell>
                                        <TableCell>
                                            <span className="font-medium">{b.owner.username ?? `User #${b.owner.id}`}</span>
                                            {b.owner.email && <span className="block text-xs text-muted-foreground">{b.owner.email}</span>}
                                        </TableCell>
                                        <TableCell>{b.resource.name ?? `Resource #${b.resource.id}`}</TableCell>
                                        <TableCell>
                                            {longDateLabel(b.start.slice(0, 10))}
                                            <span className="block text-xs text-muted-foreground tabular-nums">{isoTime(b.start)}–{isoTime(b.end)}</span>
                                        </TableCell>
                                        <TableCell><BookingStatusBadge status={b.status} /></TableCell>
                                        <TableCell><Usage b={b} /></TableCell>
                                        <TableCell className="px-4 text-right tabular-nums">{b.currency} {b.price}</TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                    <Pagination page={page} size={state.data.size} total={state.data.total} noun={['booking', 'bookings']} onPage={setPage} />
                </>
            )}
        </>
    );
}
