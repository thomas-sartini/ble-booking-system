import { Link } from 'react-router-dom';
import type { PriceView } from '@/utils/booking';

/** A booking's price with what it means ("Invoiced", "Booked price", "Not billed"), the same on every screen. */
export function BookingPrice({ view }: { view: PriceView }) {
    return (
        <span className="tabular-nums">
            {view.amount === null ? '—' : `CHF ${view.amount}`}
            <span className="block text-xs text-muted-foreground">
                {view.invoiceId !== undefined
                    ? <Link to={`/invoices/${view.invoiceId}`} className="underline-offset-4 hover:underline">{view.label}</Link>
                    : view.label}
            </span>
        </span>
    );
}
