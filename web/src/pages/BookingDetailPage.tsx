import { ArrowLeft, X } from 'lucide-react';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { toast } from 'sonner';
import { BookingPrice } from '@/components/BookingPrice';
import { BookingStatusBadge } from '@/components/BookingStatusBadge';
import { ExtendBookingDialog } from '@/components/ExtendBookingDialog';
import { PageHeader } from '@/components/PageHeader';
import { ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertAction, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { useLoad } from '@/hooks/useLoad';
import { bookingService } from '@/services/bookingService';
import { invoiceService } from '@/services/invoiceService';
import { END_REASON_LABEL, priceView } from '@/utils/booking';
import { isoTime, longDateLabel } from '@/utils/week';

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

/** Booking detail (docs/architecture/web.md): the booking plus actual start, end and end reason once the terminal reported them. */
export function BookingDetailPage() {
    const { id = '' } = useParams();
    // A finished booking is invoiced; the invoice total is what the user pays (see `priceView`).
    const { state, reload } = useLoad(async (signal) => {
        const booking = await bookingService.getBooking(id, signal);
        const billed = booking.status === 'COMPLETED' || booking.status === 'NO_SHOW';
        const invoice = billed ? (await invoiceService.listMine(signal)).find((i) => i.bookingId === booking.id) : undefined;
        return { booking, invoice };
    }, id);
    const [extending, setExtending] = useState(false);
    // A stale-page error (the booking changed meanwhile) stays visible after the reload.
    const [errorNotice, setErrorNotice] = useState<string | null>(null);

    if (state.status === 'loading') return <LoadingView label="Loading booking…" rows={2} />;
    if (state.status === 'error') {
        return (
            <>
                <BackLink />
                <ErrorView message={state.message} code={state.code} onRetry={reload} />
            </>
        );
    }

    const b = state.data.booking;
    const hasUsage = !!(b.actualStart || b.actualEnd || b.endReason);

    return (
        <>
            <PageHeader
                title={b.resource.name}
                back={<BackLink />}
                subtitle={`Booking #${b.id}`}
                meta={<div className="mt-2"><BookingStatusBadge status={b.status} /></div>}
                // `cancellable` = changeable (BOOKED, now < start − 10 min). Only a hint: the server decides.
                action={b.cancellable ? <Button onClick={() => setExtending(true)}>Extend booking</Button> : undefined}
            />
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
                            <dt className="text-muted-foreground">Price</dt>
                            <dd><BookingPrice view={priceView(b, state.data.invoice)} /></dd>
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
            {extending && (
                <ExtendBookingDialog
                    booking={b}
                    onClose={(refresh) => { setExtending(false); if (refresh) reload(); }}
                    onExtended={(updated) => {
                        setExtending(false);
                        setErrorNotice(null);
                        toast.success(`Booking extended until ${isoTime(updated.end)}.`);
                        reload();
                    }}
                    onStale={(message) => { setExtending(false); setErrorNotice(message); reload(); }}
                />
            )}
        </>
    );
}
