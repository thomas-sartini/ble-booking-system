import { useRef, useState } from 'react';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { Label } from '@/components/ui/label';
import { useLoad } from '@/hooks/useLoad';
import { ApiError } from '@/services/apiClient';
import { bookingService } from '@/services/bookingService';
import { messageForError } from '@/services/errorMessages';
import { resourceService } from '@/services/resourceService';
import type { Booking } from '@/services/types';
import { selectClass } from '@/utils/adminFilters';
import { extensionEnds, formatDuration } from '@/utils/booking';
import { isoTime, longDateLabel } from '@/utils/week';

/** The booking is out of date: the dialog closes, the page explains and reloads. */
const STALE_CODES = ['CHANGE_WINDOW_CLOSED', 'INVALID_STATUS', 'NOT_FOUND', 'FORBIDDEN'];

interface Props {
    booking: Booking;
    /** Closed without a change; `reload` is true if a request failed, so the page should refresh its data. */
    onClose: (reload: boolean) => void;
    onExtended: (booking: Booking) => void;
    /** The server says the booking cannot be changed any more (stale page). */
    onStale: (message: string) => void;
}

/**
 * Extend a booking to a later end (#222). The start is shown, not editable. The choosable ends come from the
 * resource's availability of that day, so the slot grid, windows and existing bookings are the same as when booking;
 * the server still decides.
 */
export function ExtendBookingDialog({ booking, onClose, onExtended, onStale }: Props) {
    const date = booking.start.slice(0, 10);
    // The windows are needed too: the backend keeps the extended booking inside one window (adjacent ones are not joined).
    const availability = useLoad(
        async (signal) => {
            const [grid, resource] = await Promise.all([
                resourceService.getAvailability(booking.resource.id, date, date, signal),
                resourceService.getResource(booking.resource.id, signal),
            ]);
            return { days: grid.days, windows: resource.windows, maxMinutes: grid.maxDurationMinutes };
        },
        `${booking.resource.id}|${date}`,
    );
    const [chosen, setChosen] = useState<string>('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const failed = useRef(false);
    const submitting = useRef(false);

    const ends = availability.state.status === 'ready'
        ? extensionEnds(
            availability.state.data.days.find((d) => d.date === date), booking.start, booking.end,
            availability.state.data.windows, availability.state.data.maxMinutes,
        )
        : [];
    const newEnd = ends.includes(chosen) ? chosen : (ends[0] ?? '');
    const minutesOf = (end: string) => (Date.parse(end) - Date.parse(booking.start)) / 60_000;

    const confirm = async () => {
        if (submitting.current || !newEnd) return;
        submitting.current = true;
        setBusy(true);
        setError(null);
        try {
            onExtended(await bookingService.extendBooking(booking.id, newEnd));
        } catch (err) {
            const message = messageForError(err, { INVALID_STATUS: 'This booking can no longer be extended.' });
            if (err instanceof ApiError && STALE_CODES.includes(err.code)) {
                onStale(message);
            } else {
                // Someone else took the time, or the grid changed: show why and refresh the choosable ends.
                failed.current = true;
                setError(message);
                availability.reload();
            }
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <ConfirmDialog
            title="Extend booking"
            description={`Choose a later end for your booking of ${booking.resource.name}.`}
            confirmLabel="Extend booking"
            dismissLabel="Keep as is"
            busy={busy}
            confirmDisabled={!newEnd}
            error={error}
            onConfirm={() => void confirm()}
            onDismiss={() => onClose(failed.current)}
        >
            <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
                <dt className="text-muted-foreground">Resource</dt>
                <dd>{booking.resource.name}</dd>
                <dt className="text-muted-foreground">Date</dt>
                <dd>{longDateLabel(date)}</dd>
                <dt className="text-muted-foreground">Start</dt>
                <dd>{isoTime(booking.start)}</dd>
                <dt className="text-muted-foreground">Current end</dt>
                <dd>{isoTime(booking.end)}</dd>
            </dl>
            {availability.state.status === 'loading' && (
                <p role="status" className="text-sm text-muted-foreground">Loading free times…</p>
            )}
            {availability.state.status === 'error' && (
                <p role="alert" className="text-sm text-destructive">{availability.state.message}</p>
            )}
            {availability.state.status === 'ready' && ends.length === 0 && (
                <p role="status" className="text-sm text-muted-foreground">
                    The resource is not free after the current end, so this booking cannot be extended.
                </p>
            )}
            {ends.length > 0 && (
                <div className="grid gap-1.5">
                    <Label htmlFor="extend-end">New end</Label>
                    <select id="extend-end" className={selectClass} value={newEnd} disabled={busy} onChange={(e) => setChosen(e.target.value)}>
                        {ends.map((end) => (
                            <option key={end} value={end}>{isoTime(end)} ({formatDuration(minutesOf(end))} in total)</option>
                        ))}
                    </select>
                </div>
            )}
        </ConfirmDialog>
    );
}
