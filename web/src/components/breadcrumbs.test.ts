import { describe, expect, it } from 'vitest';
import { breadcrumbFor } from './breadcrumbs';

const labels = (path: string) => breadcrumbFor(path).map((c) => c.label);

describe('breadcrumbFor', () => {
    it('names every page of the navigation', () => {
        expect(labels('/resources')).toEqual(['My workspace', 'Resource catalog']);
        expect(labels('/bookings')).toEqual(['My workspace', 'My bookings']);
        expect(labels('/invoices')).toEqual(['My workspace', 'Invoices']);
        expect(labels('/account/devices')).toEqual(['Account', 'My devices']);
        expect(labels('/admin/resources')).toEqual(['Admin', 'Resources']);
        expect(labels('/admin/terminals')).toEqual(['Admin', 'Terminals']);
        expect(labels('/admin/receipt-conflicts')).toEqual(['Admin', 'Receipt conflicts']);
        expect(labels('/admin/bookings')).toEqual(['Admin', 'Bookings']);
        expect(labels('/admin/users')).toEqual(['Admin', 'Users']);
        expect(labels('/admin/audit-log')).toEqual(['Admin', 'Audit log']);
        expect(labels('/admin/invoices')).toEqual(['Admin', 'Invoices']);
    });

    it('links back to the list from a details page', () => {
        expect(breadcrumbFor('/bookings/7')).toEqual([
            { label: 'My workspace' }, { label: 'My bookings', to: '/bookings' }, { label: 'Booking details' },
        ]);
        expect(labels('/resources/5')).toEqual(['My workspace', 'Resource catalog', 'Resource details']);
        expect(labels('/invoices/3')).toEqual(['My workspace', 'Invoices', 'Invoice details']);
        expect(labels('/admin/resources/new')).toEqual(['Admin', 'Resources', 'Resource']);
    });

    it('does not take a page for another one with the same start', () => {
        expect(labels('/admin/resourcesx')).toEqual(['My workspace', 'Resource catalog']);
    });
});
