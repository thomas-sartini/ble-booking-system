import { ArrowLeft } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { BookingStatusBadge } from '@/components/BookingStatusBadge';
import { PageHeader } from '@/components/PageHeader';
import { ErrorView, LoadingView } from '@/components/StateViews';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { useLoad } from '@/hooks/useLoad';
import { bookingService } from '@/services/bookingService';
import type { BookingEndReason } from '@/services/types';
import { isoTime, longDateLabel } from '@/utils/week';

const END_REASON_LABEL: Record<BookingEndReason, string> = {
    CHECK_OUT: 'Checked out at the terminal',
    AUTO_END: 'Ended automatically by the terminal',
    MISSING_CHECKOUT: 'No check-out: ended at the booked end time',
};

// Date and time come from the ISO text, so they stay in the booking's (Zurich) time.
const dateTimeOf = (iso: string) => `${longDateLabel(iso.slice(0, 10))}, ${isoTime(iso)}`;

function BackLink() {
    return (
        <Link to="/bookings" className="mb-1 inline-flex items-center gap-1 rounded-sm text-sm font-medium text-muted-foreground hover:text-foreground">
            <ArrowLeft className="size-4" aria-hidden="true" />
            My bookings
        </Link>
    );
}

/** Booking detail (ble-protocol.md §14): the booking plus actual start, end and end reason once the terminal reported them. */
export function BookingDetailPage() {
    const { id = '' } = useParams();
    const { state, reload } = useLoad((signal) => bookingService.getBooking(id, signal), id);

    if (state.status === 'loading') return <LoadingView label="Loading booking…" rows={2} />;
    if (state.status === 'error') {
        return (
            <>
                <BackLink />
                <ErrorView message={state.message} code={state.code} onRetry={reload} />
            </>
        );
    }

    const b = state.data;
    const hasUsage = !!(b.actualStart || b.actualEnd || b.endReason);

    return (
        <>
            <PageHeader
                title={b.resource.name}
                back={<BackLink />}
                subtitle={`Booking #${b.id}`}
                meta={<div className="mt-2"><BookingStatusBadge status={b.status} /></div>}
            />
            <div className="grid gap-4 md:grid-cols-2">
                <Card>
                    <CardHeader><CardTitle>Booked time</CardTitle></CardHeader>
                    <CardContent>
                        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
                            <dt className="text-muted-foreground">Date</dt>
                            <dd>{longDateLabel(b.start.slice(0, 10))}</dd>
                            <dt className="text-muted-foreground">Time slot</dt>
                            <dd>{isoTime(b.start)}–{isoTime(b.end)}</dd>
                            <dt className="text-muted-foreground">Location</dt>
                            <dd>{b.resource.position ?? '—'}</dd>
                            <dt className="text-muted-foreground">Total</dt>
                            <dd className="tabular-nums">{b.currency} {b.price}</dd>
                        </dl>
                    </CardContent>
                </Card>
                {hasUsage && (
                    <Card>
                        <CardHeader><CardTitle>Actual use</CardTitle></CardHeader>
                        <CardContent>
                            <dl aria-label="Actual use" className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
                                {b.actualStart && (
                                    <>
                                        <dt className="text-muted-foreground">Checked in</dt>
                                        <dd>{dateTimeOf(b.actualStart)}</dd>
                                    </>
                                )}
                                {b.actualEnd && (
                                    <>
                                        <dt className="text-muted-foreground">Ended</dt>
                                        <dd>{dateTimeOf(b.actualEnd)}</dd>
                                    </>
                                )}
                                {b.endReason && (
                                    <>
                                        <dt className="text-muted-foreground">End reason</dt>
                                        <dd>{END_REASON_LABEL[b.endReason]}</dd>
                                    </>
                                )}
                            </dl>
                        </CardContent>
                    </Card>
                )}
            </div>
        </>
    );
}
