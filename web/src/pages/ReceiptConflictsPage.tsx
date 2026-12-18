import { X } from 'lucide-react';
import { useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertAction, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { adminService } from '@/services/adminService';
import { ApiError } from '@/services/apiClient';
import { messageForError } from '@/services/errorMessages';
import type { ReceiptAction, ReceiptConflict, ReceiptConflictReason } from '@/services/types';
import { formatInstant } from '@/utils/week';

const CONFLICT_GONE = 'This conflict is no longer open. The list has been refreshed.';
const NOTE_MAX = 500;

const ACTION_LABEL: Record<ReceiptAction, string> = {
    CHECK_IN: 'Check-in',
    CHECK_OUT: 'Check-out',
    AUTO_END: 'Auto end',
};

// docs/specs/ble/recovery-and-sync.md
const REASON: Record<ReceiptConflictReason, { label: string; text: string }> = {
    LATE_SYNC: { label: 'Late sync', text: 'Check-in arrived after the booking was marked as no-show.' },
    BOOKING_CANCELLED: { label: 'Booking cancelled', text: 'Receipt for a cancelled booking.' },
    ALREADY_STARTED: { label: 'Already started', text: 'Check-in for a booking that was already checked in or completed.' },
    AUTO_END: { label: 'Auto end', text: 'The terminal ended the loan itself. Please review.' },
    OUT_OF_ORDER: { label: 'Out of order', text: 'End receipt arrived before the check-in receipt.' },
    LATE_CHECKOUT: { label: 'Late check-out', text: 'End receipt after the booking was closed as missing check-out.' },
    ALREADY_ENDED: { label: 'Already ended', text: 'An earlier end receipt already completed the booking.' },
    WRONG_DEVICE: { label: 'Wrong device', text: 'The device does not belong to the booking owner. Not applied.' },
    UNTRUSTED_TIME: { label: 'Untrusted time', text: 'The terminal clock was not synchronized.' },
};

/** Admin → Receipt conflicts (docs/architecture/web.md): open conflicts, "Mark resolved" with a note. */
export function ReceiptConflictsPage() {
    const { state, reload } = useLoad((signal) => adminService.listOpenReceiptConflicts(signal), 'receipt-conflicts');
    const [toResolve, setToResolve] = useState<ReceiptConflict | null>(null);
    const [note, setNote] = useState('');
    const [noteError, setNoteError] = useState<string | null>(null);
    const [resolveError, setResolveError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [notice, setNotice] = useState<string | null>(null);
    const submitting = useRef(false);

    const start = (c: ReceiptConflict) => {
        setNote('');
        setNoteError(null);
        setResolveError(null);
        setNotice(null);
        setToResolve(c);
    };

    const confirmResolve = async () => {
        if (!toResolve || submitting.current) return;
        const text = note.trim();
        if (!text) {
            setNoteError('Please describe how the conflict was handled.');
            return;
        }
        submitting.current = true;
        setBusy(true);
        setNoteError(null);
        setResolveError(null);
        try {
            await adminService.resolveReceiptConflict(toResolve.receiptId, text);
            toast.success('Conflict marked as resolved.');
            setToResolve(null);
            reload();
        } catch (err) {
            if (err instanceof ApiError && err.code === 'NOT_FOUND') {
                setToResolve(null);
                setNotice(CONFLICT_GONE);
                reload();
            } else {
                setResolveError(messageForError(err, { FORBIDDEN: ADMIN_ONLY_MESSAGE }));
            }
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <>
            <PageHeader
                title="Receipt conflicts"
                subtitle="Terminal receipts that did not fit their booking. Check each one and mark it as resolved."
            />
            {notice && (
                <Alert variant="destructive" className="mb-4 border-danger-foreground/25 bg-danger pr-12">
                    <AlertDescription className="text-danger-foreground">{notice}</AlertDescription>
                    <AlertAction>
                        <Button variant="ghost" size="icon-sm" aria-label="Dismiss" onClick={() => setNotice(null)}>
                            <X aria-hidden="true" />
                        </Button>
                    </AlertAction>
                </Alert>
            )}
            {state.status === 'loading' && <LoadingView label="Loading conflicts…" rows={2} />}
            {state.status === 'error' && (
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            )}
            {state.status === 'ready' && state.data.length === 0 && (
                <EmptyView message="No open conflicts" text="Conflicts from synchronized receipts will show up here." />
            )}
            {state.status === 'ready' && state.data.length > 0 && (
                <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                    <Table>
                        <TableHeader className="bg-muted/60">
                            <TableRow>
                                <TableHead className="px-4">Received</TableHead>
                                <TableHead>Booking</TableHead>
                                <TableHead>Event</TableHead>
                                <TableHead>Reason</TableHead>
                                <TableHead className="px-4">Actions</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {state.data.map((c) => (
                                <TableRow key={c.receiptId} className="h-16">
                                    <TableCell className="px-4">{formatInstant(c.receivedAt)}</TableCell>
                                    <TableCell>
                                        <Link to={`/bookings/${c.bid}`} className="font-medium tabular-nums underline-offset-4 hover:underline">
                                            Booking #{c.bid}
                                        </Link>
                                    </TableCell>
                                    <TableCell>
                                        {ACTION_LABEL[c.act]}
                                        <span className="block text-xs text-muted-foreground tabular-nums">Terminal #{c.tid}, event {c.en}</span>
                                    </TableCell>
                                    <TableCell className="whitespace-normal">
                                        <Badge variant="warning">{REASON[c.reason]?.label ?? c.reason}</Badge>
                                        {REASON[c.reason] && <span className="mt-1 block text-xs text-muted-foreground">{REASON[c.reason].text}</span>}
                                    </TableCell>
                                    <TableCell className="px-4">
                                        <Button
                                            variant="outline"
                                            size="sm"
                                            aria-label={`Mark conflict of booking #${c.bid} (terminal #${c.tid}, event ${c.en}) as resolved`}
                                            onClick={() => start(c)}
                                        >
                                            Mark resolved
                                        </Button>
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
                </div>
            )}

            {toResolve && (
                <ConfirmDialog
                    title="Mark conflict as resolved?"
                    description={`Booking #${toResolve.bid}, ${ACTION_LABEL[toResolve.act]} from terminal #${toResolve.tid} (event ${toResolve.en}).`}
                    confirmLabel="Mark resolved"
                    busy={busy}
                    error={resolveError}
                    onConfirm={() => void confirmResolve()}
                    onDismiss={() => setToResolve(null)}
                >
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="conflict-note">Note</Label>
                        <textarea
                            id="conflict-note"
                            rows={4}
                            maxLength={NOTE_MAX}
                            value={note}
                            aria-invalid={!!noteError}
                            aria-describedby={noteError ? 'conflict-note-error' : undefined}
                            onChange={(e) => setNote(e.target.value)}
                            className="w-full rounded-md border border-input bg-transparent px-2.5 py-2 text-base shadow-xs outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 aria-invalid:border-destructive md:text-sm dark:bg-input/30"
                        />
                        {noteError && <p id="conflict-note-error" className="text-sm text-destructive">{noteError}</p>}
                    </div>
                </ConfirmDialog>
            )}
        </>
    );
}
