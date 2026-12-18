/** Breadcrumb of the page header, derived from the path. */
export interface Crumb { label: string; to?: string }

/** The pages of the navigation, matched by path prefix; `detail` labels the page below one, e.g. /bookings/7. */
const SECTIONS: { prefix: string; parent: string; label: string; detail?: string }[] = [
    { prefix: '/resources', parent: 'My workspace', label: 'Resource catalog', detail: 'Resource details' },
    { prefix: '/bookings', parent: 'My workspace', label: 'My bookings', detail: 'Booking details' },
    { prefix: '/invoices', parent: 'My workspace', label: 'Invoices', detail: 'Invoice details' },
    { prefix: '/account/devices', parent: 'Account', label: 'My devices' },
    { prefix: '/admin/resources', parent: 'Admin', label: 'Resources', detail: 'Resource' },
    { prefix: '/admin/terminals', parent: 'Admin', label: 'Terminals' },
    { prefix: '/admin/receipt-conflicts', parent: 'Admin', label: 'Receipt conflicts' },
    { prefix: '/admin/bookings', parent: 'Admin', label: 'Bookings' },
    { prefix: '/admin/users', parent: 'Admin', label: 'Users' },
    { prefix: '/admin/audit-log', parent: 'Admin', label: 'Audit log' },
    { prefix: '/admin/invoices', parent: 'Admin', label: 'Invoices' },
];

export function breadcrumbFor(pathname: string): Crumb[] {
    const section = SECTIONS.find((s) => pathname === s.prefix || pathname.startsWith(s.prefix + '/'));
    if (!section) return [{ label: 'My workspace' }, { label: 'Resource catalog' }]; // unknown paths go to /resources
    const root = { label: section.parent };
    const isDetail = section.detail && pathname.length > section.prefix.length + 1;
    return isDetail
        ? [root, { label: section.label, to: section.prefix }, { label: section.detail! }]
        : [root, { label: section.label }];
}
