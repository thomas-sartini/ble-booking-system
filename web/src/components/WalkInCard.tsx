import { Zap } from 'lucide-react';
import { useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { Button } from '@/components/ui/button';
import { useLoad } from '@/hooks/useLoad';
import { ApiError } from '@/services/apiClient';
import { bookingService } from '@/services/bookingService';
import { messageForError } from '@/services/errorMessages';
import type { ResourceDetails } from '@/services/types';
import { isoTime } from '@/utils/week';

const WALK_IN_ERRORS = {
    BOOKING_OVERLAP: 'Someone else just started using or booked this resource. The options have been refreshed.',
    OUTSIDE_AVAILABILITY: 'This duration no longer fits into the bookable hours. The options have been refreshed.',
};

/** "HH:mm" of an ISO time with offset plus some minutes, in the same local time. */
function endTime(start: string, minutes: number): string {
    const [h, m] = isoTime(start).split(':').map(Number);
    const total = (h * 60 + m + minutes) % (24 * 60);
    return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`;
}

/**
 * "Use now" without a prior booking (FR-03.05). Shown only while the resource is free right now and at least one
 * duration ends before the next booking and the end of the bookable window. Creates a normal booking from now and
 * opens it, so the usual BLE check-in follows.
 */
export function WalkInCard({ resource, refreshKey }: { resource: ResourceDetails; refreshKey: number }) {
    const navigate = useNavigate();
    const [reloadKey, setReloadKey] = useState(0);
    const { state } = useLoad(
        (signal) => bookingService.getWalkInOptions(resource.id, signal),
        `${resource.id}-${refreshKey}-${reloadKey}`,
    );
    const [open, setOpen] = useState(false);
    const [minutes, setMinutes] = useState<number | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const submitting = useRef(false);

    if (state.status !== 'ready' || !state.data.freeUntil || state.data.durations.length === 0) return null;
    const options = state.data;

    const start = () => {
        setMinutes(options.durations[0]);
        setError(null);
        setOpen(true);
    };

    const confirm = async () => {
        if (submitting.current || minutes === null) return;
        submitting.current = true;
        setBusy(true);
        setError(null);
        try {
            const booking = await bookingService.walkIn(resource.id, minutes);
            toast.success(`You can use ${resource.name} until ${isoTime(booking.end)}. Check in at the terminal with the app.`);
            navigate(`/bookings/${booking.id}`);
        } catch (err) {
            setError(messageForError(err, WALK_IN_ERRORS));
            if (err instanceof ApiError && (err.code === 'BOOKING_OVERLAP' || err.code === 'OUTSIDE_AVAILABILITY')) {
                setOpen(false);
                setReloadKey((k) => k + 1);
                toast.error(messageForError(err, WALK_IN_ERRORS));
            }
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <section
            aria-labelledby="walk-in-title"
            className="mb-6 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-success-foreground/25 bg-success px-4 py-3"
        >
            <div>
                <h2 id="walk-in-title" className="font-semibold text-success-foreground">Free right now</h2>
                <p className="text-sm text-foreground/80">
                    Available until {isoTime(options.freeUntil!)}. Start using it without booking ahead.
                </p>
            </div>
            <Button onClick={start}><Zap aria-hidden="true" />Use now</Button>

            {open && (
                <ConfirmDialog
                    title={`Use ${resource.name} now`}
                    description={`Starts at ${isoTime(options.start)}. Choose how long you need it.`}
                    confirmLabel="Start now"
                    busy={busy}
                    error={error}
                    onConfirm={() => void confirm()}
                    onDismiss={() => setOpen(false)}
                >
                    <fieldset className="flex flex-col gap-2">
                        <legend className="mb-2 text-sm font-medium">Duration</legend>
                        {options.durations.map((m) => (
                            <label key={m} className="flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2 has-checked:border-primary">
                                <input
                                    type="radio"
                                    name="walk-in-duration"
                                    value={m}
                                    checked={minutes === m}
                                    onChange={() => setMinutes(m)}
                                />
                                <span className="font-medium">{m} min</span>
                                <span className="text-sm text-muted-foreground">until {endTime(options.start, m)}</span>
                            </label>
                        ))}
                    </fieldset>
                </ConfirmDialog>
            )}
        </section>
    );
}
