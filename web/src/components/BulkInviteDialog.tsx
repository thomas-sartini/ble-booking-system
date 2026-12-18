import { Download, FileUp } from 'lucide-react';
import { useId, useMemo, useRef, useState, type ChangeEvent } from 'react';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
    Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle,
} from '@/components/ui/dialog';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { adminService, MAX_BULK_INVITATIONS } from '@/services/adminService';
import { messageForError } from '@/services/errorMessages';
import type { BulkInvitationResult, BulkInvitationStatus, Role } from '@/services/types';
import { selectClass } from '@/utils/adminFilters';
import { CSV_TEMPLATE, MAX_CSV_BYTES, parseInvitationCsv } from '@/utils/invitationCsv';
import { ROLE_LABEL, ROLE_VALUES } from '@/utils/roles';

const RESULT_LABEL: Record<BulkInvitationStatus, { label: string; variant: 'success' | 'warning' | 'danger' }> = {
    CREATED: { label: 'Invited', variant: 'success' },
    USER_EXISTS: { label: 'Already registered', variant: 'warning' },
    DUPLICATE: { label: 'Duplicate', variant: 'warning' },
    INVALID: { label: 'Invalid', variant: 'danger' },
};

interface Props {
    /** Called once the invitations are created, so the list of open invitations can be reloaded. */
    onInvited: () => void;
    onClose: () => void;
}

/**
 * Invite many people from a CSV file (FR-01.01). Three steps in one dialog: choose the file, check the rows
 * (the file is read in the browser, nothing is sent yet), see what happened to every row. Rows with a problem are
 * not sent; the server checks every row again and answers for each.
 */
export function BulkInviteDialog({ onInvited, onClose }: Props) {
    const fileId = useId();
    const roleId = useId();
    const submitting = useRef(false);
    const fileInput = useRef<HTMLInputElement>(null);
    const [defaultRole, setDefaultRole] = useState<Role>('STUDENT');
    const [file, setFile] = useState<{ name: string; text: string } | null>(null);
    const [fileError, setFileError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [result, setResult] = useState<BulkInvitationResult | null>(null);

    const rows = useMemo(() => (file ? parseInvitationCsv(file.text, defaultRole) : []), [file, defaultRole]);
    const sendable = rows.filter((r) => r.problem === null);
    const tooMany = rows.length > MAX_BULK_INVITATIONS;

    const choose = async (e: ChangeEvent<HTMLInputElement>) => {
        const chosen = e.target.files?.[0];
        e.target.value = ''; // the same file can be chosen again after it was fixed
        setFile(null);
        setError(null);
        setFileError(null);
        if (!chosen) return;
        if (chosen.size > MAX_CSV_BYTES) return setFileError(`The file is larger than ${MAX_CSV_BYTES / 1024} kB.`);
        let text: string;
        try {
            text = await chosen.text();
        } catch {
            return setFileError('The file could not be read.');
        }
        if (parseInvitationCsv(text, defaultRole).length === 0) {
            return setFileError('The file has no rows. Use one row per person: email, role.');
        }
        setFile({ name: chosen.name, text });
    };

    const send = async () => {
        if (submitting.current || sendable.length === 0 || tooMany) return;
        submitting.current = true;
        setBusy(true);
        setError(null);
        try {
            setResult(await adminService.createInvitations(sendable.map((r) => ({ email: r.email, role: r.role }))));
            onInvited();
        } catch (err) {
            setError(messageForError(err, { FORBIDDEN: ADMIN_ONLY_MESSAGE }));
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <Dialog open onOpenChange={(open) => { if (!open && !busy) onClose(); }}>
            <DialogContent
                showCloseButton={false}
                className="sm:max-w-3xl"
                onEscapeKeyDown={(e) => { if (busy) e.preventDefault(); }}
                onInteractOutside={(e) => { if (busy) e.preventDefault(); }}
            >
                <DialogHeader>
                    <DialogTitle>Invite users from a CSV file</DialogTitle>
                    <DialogDescription>
                        {result
                            ? 'The invitations were created. Everyone invited gets an email with a link that works once and is valid for 72 hours.'
                            : `One row per person: email and, optionally, role (STUDENT, STAFF or ADMIN). Up to ${MAX_BULK_INVITATIONS} rows. Inviting an address again replaces its open invitation.`}
                    </DialogDescription>
                </DialogHeader>

                {!result && (
                    <div className="flex flex-col gap-4">
                        <div className="grid gap-4 sm:grid-cols-2">
                            <div className="flex flex-col gap-2">
                                <Label htmlFor={fileId}>CSV file</Label>
                                <div className="flex items-center gap-3">
                                    <input
                                        id={fileId}
                                        ref={fileInput}
                                        type="file"
                                        accept=".csv,.txt,text/csv,text/plain"
                                        disabled={busy}
                                        onChange={(e) => void choose(e)}
                                        className="peer sr-only"
                                    />
                                    <Button type="button" variant="outline" disabled={busy} tabIndex={-1} aria-hidden="true"
                                        className="peer-focus-visible:border-ring peer-focus-visible:ring-3 peer-focus-visible:ring-ring/50"
                                        onClick={() => fileInput.current?.click()}>
                                        {file ? 'Choose another file' : 'Choose file'}
                                    </Button>
                                    <span className="min-w-0 truncate text-sm text-muted-foreground">{file?.name ?? 'No file chosen'}</span>
                                </div>
                                <a
                                    href={`data:text/csv;charset=utf-8,${encodeURIComponent(CSV_TEMPLATE)}`}
                                    download="invitations-template.csv"
                                    className="inline-flex items-center gap-1.5 text-sm text-muted-foreground underline-offset-4 hover:underline"
                                >
                                    <Download className="size-4" aria-hidden="true" />Download a template
                                </a>
                            </div>
                            <div className="flex flex-col gap-2">
                                <Label htmlFor={roleId}>Role for rows without a role</Label>
                                <select id={roleId} className={selectClass} value={defaultRole} disabled={busy}
                                    onChange={(e) => setDefaultRole(e.target.value as Role)}>
                                    {ROLE_VALUES.map((r) => <option key={r} value={r}>{ROLE_LABEL[r]}</option>)}
                                </select>
                            </div>
                        </div>

                        {fileError && (
                            <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                                <AlertDescription className="text-danger-foreground">{fileError}</AlertDescription>
                            </Alert>
                        )}
                        {tooMany && (
                            <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                                <AlertDescription className="text-danger-foreground">
                                    The file has {rows.length} rows, at most {MAX_BULK_INVITATIONS} are possible at once. Split the file and upload it in parts.
                                </AlertDescription>
                            </Alert>
                        )}

                        {file && !tooMany && (
                            <section aria-label="Preview">
                                <p className="mb-2 text-sm" aria-live="polite">
                                    <FileUp className="mr-1.5 inline size-4 align-text-bottom" aria-hidden="true" />
                                    <strong>{file.name}</strong>: {sendable.length} of {rows.length} {rows.length === 1 ? 'row' : 'rows'} ready
                                    {sendable.length < rows.length && <>, {rows.length - sendable.length} with a problem will be skipped</>}.
                                </p>
                                <div className="max-h-72 overflow-auto rounded-md border">
                                    <Table aria-label="Rows of the file">
                                        <TableHeader>
                                            <TableRow>
                                                <TableHead className="w-12">Row</TableHead>
                                                <TableHead>Email</TableHead>
                                                <TableHead>Role</TableHead>
                                                <TableHead>Check</TableHead>
                                            </TableRow>
                                        </TableHeader>
                                        <TableBody>
                                            {rows.map((r) => (
                                                <TableRow key={r.row}>
                                                    <TableCell>{r.row}</TableCell>
                                                    <TableCell className="break-all">{r.email || '—'}</TableCell>
                                                    <TableCell>{ROLE_LABEL[r.role]}</TableCell>
                                                    <TableCell className="whitespace-normal">
                                                        {r.problem === null
                                                            ? <Badge variant="success">Ready</Badge>
                                                            : <span className="text-danger-foreground"><Badge variant="danger">Skipped</Badge> {r.problem}</span>}
                                                    </TableCell>
                                                </TableRow>
                                            ))}
                                        </TableBody>
                                    </Table>
                                </div>
                            </section>
                        )}
                    </div>
                )}

                {result && (
                    <section aria-label="Result" className="flex flex-col gap-3">
                        <p className="text-sm" aria-live="polite">
                            <strong>{result.created} {result.created === 1 ? 'invitation' : 'invitations'} sent</strong>
                            {result.failed > 0 && <>, {result.failed} not sent</>}.
                        </p>
                        <div className="max-h-72 overflow-auto rounded-md border">
                            <Table aria-label="Result per row">
                                <TableHeader>
                                    <TableRow>
                                        <TableHead className="w-12">Row</TableHead>
                                        <TableHead>Email</TableHead>
                                        <TableHead>Role</TableHead>
                                        <TableHead>Result</TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {result.rows.map((r) => (
                                        <TableRow key={r.position}>
                                            <TableCell>{r.position}</TableCell>
                                            <TableCell className="break-all">{r.email || '—'}</TableCell>
                                            <TableCell>{r.role ? ROLE_LABEL[r.role] : '—'}</TableCell>
                                            <TableCell className="whitespace-normal">
                                                <Badge variant={RESULT_LABEL[r.status].variant}>{RESULT_LABEL[r.status].label}</Badge>
                                                {r.message && <span className="ml-2 text-muted-foreground">{r.message}</span>}
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                    </section>
                )}

                {error && (
                    <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                        <AlertDescription className="text-danger-foreground">{error}</AlertDescription>
                    </Alert>
                )}

                <DialogFooter>
                    {result ? (
                        <Button onClick={onClose}>Done</Button>
                    ) : (
                        <>
                            <Button variant="outline" onClick={onClose} disabled={busy}>Cancel</Button>
                            <Button onClick={() => void send()} disabled={busy || sendable.length === 0 || tooMany}>
                                {busy ? 'Please wait…' : sendable.length > 0 && !tooMany
                                    ? `Send ${sendable.length} ${sendable.length === 1 ? 'invitation' : 'invitations'}`
                                    : 'Send invitations'}
                            </Button>
                        </>
                    )}
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}
