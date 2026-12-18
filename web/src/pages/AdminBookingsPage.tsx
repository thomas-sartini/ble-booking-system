import { X } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { FilterField, Pagination } from '@/components/AdminList';
import { BookingStatusBadge } from '@/components/BookingStatusBadge';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertAction, AlertDescription } from '@/components/ui/alert';
import {
    AlertDialog, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter,
    AlertDialogHeader, AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { dateRange, selectClass } from '@/utils/adminFilters';
import { adminService } from '@/services/adminService';
import { ApiError } from '@/services/apiClient';
import { messageForError } from '@/services/errorMessages';
import { isChangeable } from '@/utils/booking';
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
    const [toCancel, setToCancel] = useState<AdminBooking | null>(null);
    const [busy, setBusy] = useState(false);
    const [cancelError, setCancelError] = useState<string | null>(null);
    // A stale-list error (the booking changed meanwhile) stays visible after the reload.
    const [errorNotice, setErrorNotice] = useState<string | null>(null);
    const submitting = useRef(false);
    // The dialog is opened by state, so remember the opener to give focus back on close.
    const opener = useRef<Element | null>(null);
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

    const startCancel = (b: AdminBooking) => {
        opener.current = document.activeElement;
        setCancelError(null);
        setToCancel(b);
    };

    const confirmCancel = async () => {
        if (!toCancel || submitting.current) return;
        submitting.current = true;
        setBusy(true);
        setCancelError(null);
        try {
            await adminService.cancelBooking(toCancel.id);
            setToCancel(null);
            setErrorNotice(null);
            toast.success(`Booking #${toCancel.id} cancelled. The owner is notified by email.`);
            reload();
        } catch (err) {
            const message = messageForError(err, { FORBIDDEN: ADMIN_ONLY_MESSAGE });
            if (err instanceof ApiError && ['INVALID_STATUS', 'CHANGE_WINDOW_CLOSED', 'NOT_FOUND'].includes(err.code)) {
                // The list is out of date: close the dialog, explain, and refresh.
                setToCancel(null);
                setErrorNotice(message);
                reload();
            } else {
                setCancelError(message);
            }
        } finally {
            submitting.current = false;
            setBusy(false);
        }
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

            {errorNotice && (
                <Alert variant="destructive" className="mb-4 border-danger-foreground/25 bg-danger pr-12">
                    <AlertDescription className="text-danger-foreground">{errorNotice}</AlertDescription>
                    <AlertAction>
                        <Button variant="ghost" size="icon-sm" aria-label="Dismiss" onClick={() => setErrorNotice(null)}>
                            <X aria-hidden="true" />
                        </Button>
                    </AlertAction>
                </Alert>
            )}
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
                                    <TableHead className="text-right">Booked price</TableHead>
                                    <TableHead className="px-4">Actions</TableHead>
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
                                        <TableCell className="text-right tabular-nums">{b.currency} {b.price}</TableCell>
                                        <TableCell className="px-4">
                                            {/* Only a hint (BOOKED and now < start − 10 min): the server decides. */}
                                            {isChangeable(b) && (
                                                <Button
                                                    variant="outline" size="sm"
                                                    aria-label={`Cancel booking #${b.id} of ${b.owner.username ?? `user #${b.owner.id}`}`}
                                                    onClick={() => startCancel(b)}
                                                >
                                                    Cancel booking
                                                </Button>
                                            )}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                    <Pagination page={page} size={state.data.size} total={state.data.total} noun={['booking', 'bookings']} onPage={setPage} />
                </>
            )}

            <AlertDialog open={!!toCancel} onOpenChange={(open) => { if (!open && !busy) setToCancel(null); }}>
                {toCancel && (
                    <AlertDialogContent
                        onCloseAutoFocus={(e) => {
                            e.preventDefault();
                            if (opener.current instanceof HTMLElement && opener.current.isConnected) opener.current.focus();
                        }}
                    >
                        <AlertDialogHeader>
                            <AlertDialogTitle>Cancel this booking?</AlertDialogTitle>
                            <AlertDialogDescription>
                                The slot becomes available again and the owner receives a cancellation email.
                            </AlertDialogDescription>
                        </AlertDialogHeader>
                        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
                            <dt className="text-muted-foreground">Resource</dt>
                            <dd>{toCancel.resource.name ?? `Resource #${toCancel.resource.id}`}</dd>
                            <dt className="text-muted-foreground">Owner</dt>
                            <dd>{toCancel.owner.username ?? `User #${toCancel.owner.id}`}{toCancel.owner.email && ` (${toCancel.owner.email})`}</dd>
                            <dt className="text-muted-foreground">Date</dt>
                            <dd>{longDateLabel(toCancel.start.slice(0, 10))}</dd>
                            <dt className="text-muted-foreground">Time</dt>
                            <dd>{isoTime(toCancel.start)}–{isoTime(toCancel.end)}</dd>
                        </dl>
                        {cancelError && (
                            <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                                <AlertDescription className="text-danger-foreground">{cancelError}</AlertDescription>
                            </Alert>
                        )}
                        <AlertDialogFooter>
                            <AlertDialogCancel disabled={busy}>Keep booking</AlertDialogCancel>
                            {/* A plain Button, not AlertDialogAction: the dialog must stay open while the request runs or fails. */}
                            <Button variant="destructive" onClick={() => void confirmCancel()} disabled={busy}>
                                {busy ? 'Please wait…' : 'Yes, cancel booking'}
                            </Button>
                        </AlertDialogFooter>
                    </AlertDialogContent>
                )}
            </AlertDialog>
        </>
    );
}
