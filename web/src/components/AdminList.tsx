import type { ReactNode } from 'react';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';

/** Label above a filter control. */
export function FilterField({ id, label, children }: { id: string; label: string; children: ReactNode }) {
    return (
        <div className="flex flex-col gap-2">
            <Label htmlFor={id}>{label}</Label>
            {children}
        </div>
    );
}

/** "Page 2 of 5 · 93 entries" with Previous/Next. Hidden while everything fits on one page. */
export function Pagination({ page, size, total, noun, onPage }: {
    page: number;
    size: number;
    total: number;
    noun: [singular: string, plural: string];
    onPage: (page: number) => void;
}) {
    const pages = Math.max(1, Math.ceil(total / size));
    return (
        <nav aria-label="Pagination" className="mt-3 flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground">
            <p aria-live="polite">
                {total} {total === 1 ? noun[0] : noun[1]}
                {pages > 1 && <> · Page {page + 1} of {pages}</>}
            </p>
            {pages > 1 && (
                <div className="flex gap-2">
                    <Button variant="outline" size="sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>
                        ← Previous
                    </Button>
                    <Button variant="outline" size="sm" disabled={page + 1 >= pages} onClick={() => onPage(page + 1)}>
                        Next →
                    </Button>
                </div>
            )}
        </nav>
    );
}
