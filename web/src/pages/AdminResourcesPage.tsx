import { Pencil, Plus } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { FilterField, Pagination } from '@/components/AdminList';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { adminService } from '@/services/adminService';
import { messageForError } from '@/services/errorMessages';
import type { AdminResourceFilter, AdminResourceSummary, ResourceStatus, TerminalStatus } from '@/services/types';
import { selectClass } from '@/utils/adminFilters';

const ADMIN_ERRORS = { FORBIDDEN: ADMIN_ONLY_MESSAGE, NOT_FOUND: 'This resource no longer exists. The list has been refreshed.' };

const STATUS: Record<ResourceStatus, { label: string; variant: 'success' | 'secondary' }> = {
    ACTIVE: { label: 'Active', variant: 'success' },
    INACTIVE: { label: 'Inactive', variant: 'secondary' },
};
const TERMINAL_LABEL: Record<TerminalStatus, string> = { ACTIVE: 'Active', INACTIVE: 'Inactive', REMOVED: 'Removed' };

interface Draft {
    q: string;
    status: '' | ResourceStatus;
}
const EMPTY: Draft = { q: '', status: '' };

/** "1 booking" / "3 bookings". */
const bookings = (n: number) => `${n} ${n === 1 ? 'booking' : 'bookings'}`;

/** Admin → Resources (FR-03.01, FR-03.02): all resources including INACTIVE, with filter, search and status switch. */
export function AdminResourcesPage() {
    const [draft, setDraft] = useState<Draft>(EMPTY);
    const [filter, setFilter] = useState<AdminResourceFilter>({});
    const [page, setPage] = useState(0);
    const { state, reload } = useLoad(
        (signal) => adminService.listResources(filter, page, signal),
        JSON.stringify({ filter, page }),
    );
    const [toDeactivate, setToDeactivate] = useState<AdminResourceSummary | null>(null);
    const [dialogError, setDialogError] = useState<string | null>(null);
    const [notice, setNotice] = useState<string | null>(null);
    const [pending, setPending] = useState<number | null>(null);
    const submitting = useRef(false);

    const apply = (e: FormEvent) => {
        e.preventDefault();
        setFilter({ q: draft.q.trim() || undefined, status: draft.status || undefined });
        setPage(0);
    };
    const filtered = Object.values(filter).some((v) => v !== undefined);
    const reset = () => {
        setDraft(EMPTY);
        setFilter({});
        setPage(0);
    };

    /** Sets the status. Returns an error text, or null when done. */
    const changeStatus = async (r: AdminResourceSummary, status: ResourceStatus): Promise<string | null> => {
        if (submitting.current) return null;
        submitting.current = true;
        setPending(r.id);
        setNotice(null);
        try {
            const result = await adminService.setResourceStatus(r.id, status);
            toast.success(status === 'INACTIVE'
                ? `${r.name} is now inactive. ${bookings(result.cancelledBookings)} cancelled.`
                : `${r.name} is active again.`);
            reload();
            return null;
        } catch (err) {
            const message = messageForError(err, ADMIN_ERRORS);
            if (message === ADMIN_ERRORS.NOT_FOUND) reload();
            return message;
        } finally {
            submitting.current = false;
            setPending(null);
        }
    };

    const reactivate = async (r: AdminResourceSummary) => {
        const message = await changeStatus(r, 'ACTIVE');
        if (message) setNotice(message);
    };

    const confirmDeactivate = async () => {
        if (!toDeactivate) return;
        setDialogError(null);
        const message = await changeStatus(toDeactivate, 'INACTIVE');
        if (message === ADMIN_ERRORS.NOT_FOUND) {
            setToDeactivate(null);
            setNotice(message);
        } else if (message) {
            setDialogError(message);
        } else {
            setToDeactivate(null);
        }
    };

    return (
        <>
            <PageHeader
                title="Resources"
                subtitle="Create and edit bookable resources, or take them out of service. Resources are never deleted, so the booking history stays."
                action={
                    <Button asChild>
                        <Link to="/admin/resources/new"><Plus aria-hidden="true" />New resource</Link>
                    </Button>
                }
            />
            <form onSubmit={apply} aria-label="Filter resources" className="mb-5 rounded-xl border bg-card p-4 shadow-xs">
                <div className="grid gap-4 sm:grid-cols-2">
                    <FilterField id="resource-search" label="Search by name">
                        <Input
                            id="resource-search"
                            value={draft.q}
                            onChange={(e) => setDraft((d) => ({ ...d, q: e.target.value }))}
                        />
                    </FilterField>
                    <FilterField id="resource-status" label="Status">
                        <select
                            id="resource-status"
                            className={selectClass}
                            value={draft.status}
                            onChange={(e) => setDraft((d) => ({ ...d, status: e.target.value as Draft['status'] }))}
                        >
                            <option value="">Any status</option>
                            <option value="ACTIVE">Active</option>
                            <option value="INACTIVE">Inactive</option>
                        </select>
                    </FilterField>
                </div>
                <div className="mt-4 flex gap-2">
                    <Button type="submit">Apply filters</Button>
                    <Button type="button" variant="ghost" onClick={reset}>Reset</Button>
                </div>
            </form>

            {notice && (
                <Alert variant="destructive" role="alert" className="mb-4 border-danger-foreground/25 bg-danger">
                    <AlertDescription className="text-danger-foreground">{notice}</AlertDescription>
                </Alert>
            )}
            {state.status === 'loading' && <LoadingView label="Loading resources…" rows={3} />}
            {state.status === 'error' && (
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            )}
            {state.status === 'ready' && state.data.items.length === 0 && (
                <EmptyView
                    message="No resources"
                    text={filtered ? 'No resource matches these filters.' : 'Create the first resource.'}
                    action={filtered ? { label: 'Reset filters', onClick: reset } : undefined}
                />
            )}
            {state.status === 'ready' && state.data.items.length > 0 && (
                <>
                    <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                        <Table>
                            <TableHeader className="bg-muted/60">
                                <TableRow>
                                    <TableHead className="px-4">Name</TableHead>
                                    <TableHead>Type</TableHead>
                                    <TableHead>Status</TableHead>
                                    <TableHead className="text-right">Price</TableHead>
                                    <TableHead>Terminal</TableHead>
                                    <TableHead className="px-4">Actions</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {state.data.items.map((r) => (
                                    <TableRow key={r.id} className="h-14">
                                        <TableCell className="px-4">
                                            <Link to={`/admin/resources/${r.id}`} className="font-medium underline-offset-2 hover:underline">
                                                {r.name}
                                            </Link>
                                            {r.position && <span className="block text-xs text-muted-foreground">{r.position}</span>}
                                        </TableCell>
                                        <TableCell>{r.type === 'MOBILE' ? 'Mobile' : 'Fixed'}</TableCell>
                                        <TableCell><Badge variant={STATUS[r.status].variant}>{STATUS[r.status].label}</Badge></TableCell>
                                        <TableCell className="text-right tabular-nums">CHF {r.pricePerHour} / h</TableCell>
                                        <TableCell>
                                            {r.terminal ? (
                                                <Link to="/admin/terminals" className="underline-offset-2 hover:underline">
                                                    #{r.terminal.id} · {TERMINAL_LABEL[r.terminal.status]}
                                                </Link>
                                            ) : (
                                                <span className="text-muted-foreground">None</span>
                                            )}
                                        </TableCell>
                                        <TableCell className="px-4">
                                            <div className="flex gap-2">
                                                <Button asChild variant="outline" size="sm">
                                                    <Link to={`/admin/resources/${r.id}`} aria-label={`Edit ${r.name}`}>
                                                        <Pencil aria-hidden="true" />Edit
                                                    </Link>
                                                </Button>
                                                {r.status === 'ACTIVE' ? (
                                                    <Button
                                                        variant="outline"
                                                        size="sm"
                                                        disabled={pending !== null}
                                                        aria-label={`Deactivate ${r.name}`}
                                                        onClick={() => { setDialogError(null); setNotice(null); setToDeactivate(r); }}
                                                    >
                                                        Deactivate
                                                    </Button>
                                                ) : (
                                                    <Button
                                                        variant="outline"
                                                        size="sm"
                                                        disabled={pending !== null}
                                                        aria-label={`Reactivate ${r.name}`}
                                                        onClick={() => void reactivate(r)}
                                                    >
                                                        Reactivate
                                                    </Button>
                                                )}
                                            </div>
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                    <Pagination page={page} size={state.data.size} total={state.data.total} noun={['resource', 'resources']} onPage={setPage} />
                </>
            )}

            {toDeactivate && (
                <ConfirmDialog
                    title={`Deactivate ${toDeactivate.name}?`}
                    description="The resource is taken out of service."
                    confirmLabel="Deactivate resource"
                    destructive
                    busy={pending !== null}
                    error={dialogError}
                    onConfirm={() => void confirmDeactivate()}
                    onDismiss={() => setToDeactivate(null)}
                >
                    <ul className="list-disc space-y-1 pl-5 text-sm">
                        <li>It disappears from the catalog and can no longer be booked, not even as a walk-in.</li>
                        <li><strong>All future bookings are cancelled</strong> (status booked, start in the future). Their owners get the cancellation email.</li>
                        <li>Bookings that are already checked in are not touched.</li>
                        <li>You can reactivate the resource later; cancelled bookings are not restored.</li>
                    </ul>
                </ConfirmDialog>
            )}
        </>
    );
}
