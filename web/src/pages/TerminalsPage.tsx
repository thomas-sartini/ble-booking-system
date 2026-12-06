import { AlertTriangle, Check, Copy, Pause, Plus, Trash2, X } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { adminService } from '@/services/adminService';
import { ApiError } from '@/services/apiClient';
import { messageForError } from '@/services/errorMessages';
import { resourceService } from '@/services/resourceService';
import type { ProvisioningBundle, ResourceSummary, Terminal, TerminalStatus } from '@/services/types';
import { formatInstant } from '@/utils/week';

const ADMIN_ERRORS = { FORBIDDEN: ADMIN_ONLY_MESSAGE };
const TERMINAL_GONE = 'This terminal no longer exists. The list has been refreshed.';

const STATUS: Record<TerminalStatus, { label: string; variant: 'success' | 'warning' | 'secondary'; icon: typeof Check }> = {
    ACTIVE: { label: 'Active', variant: 'success', icon: Check },
    INACTIVE: { label: 'Inactive', variant: 'warning', icon: Pause },
    REMOVED: { label: 'Removed', variant: 'secondary', icon: Trash2 },
};

function TerminalStatusBadge({ status }: { status: TerminalStatus }) {
    const { label, variant, icon: Icon } = STATUS[status];
    return <Badge variant={variant}><Icon aria-hidden="true" />{label}</Badge>;
}

const selectClass =
    'h-9 w-full rounded-md border border-input bg-transparent px-2.5 text-base shadow-xs outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 aria-invalid:border-destructive md:text-sm dark:bg-input/30';

interface Loaded {
    terminals: Terminal[];
    resources: ResourceSummary[];
}

async function loadAll(signal: AbortSignal): Promise<Loaded> {
    const [terminals, resources] = await Promise.all([
        adminService.listTerminals(signal),
        resourceService.listResources({}, signal),
    ]);
    return { terminals, resources };
}

/** Form "Register terminal" (resource + public key from the terminal's `keygen`, §15.1). */
function RegisterForm({ data, onRegistered, onCancel }: {
    data: Loaded;
    onRegistered: (bundle: ProvisioningBundle) => void;
    onCancel: () => void;
}) {
    const [resourceId, setResourceId] = useState('');
    const [publicKey, setPublicKey] = useState('');
    const [fieldErrors, setFieldErrors] = useState<{ resource?: string; key?: string }>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const submitting = useRef(false);
    // At most one ACTIVE/INACTIVE terminal per resource (D-S8): those resources are not offered.
    const taken = new Set(data.terminals.filter((t) => t.status !== 'REMOVED').map((t) => t.resourceId));

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (submitting.current) return;
        const key = publicKey.trim();
        const errors = {
            resource: resourceId ? undefined : 'Choose a resource.',
            key: key ? undefined : 'Paste the public key shown by the terminal.',
        };
        setFieldErrors(errors);
        setError(null);
        if (errors.resource || errors.key) return;
        submitting.current = true;
        setBusy(true);
        try {
            onRegistered(await adminService.registerTerminal({ resourceId: Number(resourceId), publicKey: key }));
        } catch (err) {
            setError(messageForError(err, { ...ADMIN_ERRORS, NOT_FOUND: 'This resource no longer exists.' }));
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <Card className="mb-6">
            <CardHeader>
                <CardTitle>Register terminal</CardTitle>
                <CardDescription>
                    Run <code>{'{"cmd":"keygen"}'}</code> on the terminal over USB and paste the public key it prints.
                </CardDescription>
            </CardHeader>
            <CardContent>
                <form noValidate onSubmit={(e) => void submit(e)} className="flex flex-col gap-4">
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="terminal-resource">Resource</Label>
                        <select
                            id="terminal-resource"
                            className={selectClass}
                            value={resourceId}
                            aria-invalid={!!fieldErrors.resource}
                            aria-describedby={fieldErrors.resource ? 'terminal-resource-error' : undefined}
                            onChange={(e) => setResourceId(e.target.value)}
                        >
                            <option value="">Choose a resource…</option>
                            {data.resources.map((r) => (
                                <option key={r.id} value={r.id} disabled={taken.has(r.id)}>
                                    {r.name}{taken.has(r.id) ? ' (has a terminal)' : ''}
                                </option>
                            ))}
                        </select>
                        {fieldErrors.resource && (
                            <p id="terminal-resource-error" className="text-sm text-destructive">{fieldErrors.resource}</p>
                        )}
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="terminal-key">Public key</Label>
                        <Input
                            id="terminal-key"
                            value={publicKey}
                            autoComplete="off"
                            spellCheck={false}
                            className="font-mono"
                            placeholder="BA…"
                            aria-invalid={!!fieldErrors.key}
                            aria-describedby={fieldErrors.key ? 'terminal-key-error' : 'terminal-key-hint'}
                            onChange={(e) => setPublicKey(e.target.value)}
                        />
                        {fieldErrors.key ? (
                            <p id="terminal-key-error" className="text-sm text-destructive">{fieldErrors.key}</p>
                        ) : (
                            <p id="terminal-key-hint" className="text-sm text-muted-foreground">P-256 key, base64url, 87 characters.</p>
                        )}
                    </div>
                    {error && (
                        <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                            <AlertDescription className="text-danger-foreground">{error}</AlertDescription>
                        </Alert>
                    )}
                    <div className="flex flex-wrap gap-2">
                        <Button type="submit" disabled={busy}>{busy ? 'Please wait…' : 'Register terminal'}</Button>
                        <Button type="button" variant="outline" onClick={onCancel} disabled={busy}>Cancel</Button>
                    </div>
                </form>
            </CardContent>
        </Card>
    );
}

/** The provisioning bundle, shown once (the backend does not keep it), with a copy button. */
function BundleCard({ bundle, onDone }: { bundle: ProvisioningBundle; onDone: () => void }) {
    const json = JSON.stringify(bundle, null, 2);
    const copy = async () => {
        try {
            await navigator.clipboard.writeText(JSON.stringify(bundle));
            toast.success('Provisioning bundle copied.');
        } catch {
            toast.error('Copying failed. Select the text and copy it manually.');
        }
    };
    return (
        <Card className="mb-6 border-success-foreground/30">
            <CardHeader>
                <CardTitle>Terminal #{bundle.terminalId} registered</CardTitle>
                <CardDescription>
                    Send this bundle to the terminal with <code>{'{"cmd":"provision","bundle":{…}}'}</code>.
                </CardDescription>
            </CardHeader>
            <CardContent className="flex flex-col gap-4">
                <Alert role="note" className="border-warning-foreground/30 bg-warning">
                    <AlertTriangle aria-hidden="true" />
                    <AlertTitle>Shown only once</AlertTitle>
                    <AlertDescription className="text-foreground/80">
                        Copy the bundle now. It cannot be displayed again after you close this box.
                    </AlertDescription>
                </Alert>
                <pre aria-label="Provisioning bundle" className="max-h-80 overflow-auto rounded-md border bg-muted p-3 font-mono text-xs">{json}</pre>
                <div className="flex flex-wrap gap-2">
                    <Button onClick={() => void copy()}><Copy aria-hidden="true" />Copy bundle</Button>
                    <Button variant="outline" onClick={onDone}>Done</Button>
                </div>
            </CardContent>
        </Card>
    );
}

/** Admin → Terminals (ble-protocol.md §14, §12.4, §15). */
export function TerminalsPage() {
    const { state, reload } = useLoad(loadAll, 'terminals');
    const [showForm, setShowForm] = useState(false);
    const [bundle, setBundle] = useState<ProvisioningBundle | null>(null);
    const [notice, setNotice] = useState<string | null>(null);
    const [pending, setPending] = useState<number | null>(null);
    const [toRemove, setToRemove] = useState<Terminal | null>(null);
    const [removeError, setRemoveError] = useState<string | null>(null);
    const submitting = useRef(false);

    const errorText = (err: unknown) => messageForError(err, { ...ADMIN_ERRORS, NOT_FOUND: TERMINAL_GONE });

    /** PATCH the status. Returns an error message for the dialog, or null when done. */
    const changeStatus = async (t: Terminal, status: TerminalStatus): Promise<string | null> => {
        if (submitting.current) return null;
        submitting.current = true;
        setPending(t.id);
        setNotice(null);
        try {
            await adminService.updateTerminalStatus(t.id, status);
            toast.success(`Terminal #${t.id} is now ${STATUS[status].label.toLowerCase()}.`);
            reload();
            return null;
        } catch (err) {
            if (err instanceof ApiError && err.code === 'NOT_FOUND') reload();
            return errorText(err);
        } finally {
            submitting.current = false;
            setPending(null);
        }
    };

    const toggle = async (t: Terminal) => {
        const message = await changeStatus(t, t.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE');
        if (message) setNotice(message);
    };

    const confirmRemove = async () => {
        if (!toRemove) return;
        setRemoveError(null);
        const message = await changeStatus(toRemove, 'REMOVED');
        if (message === TERMINAL_GONE) {
            setToRemove(null);
            setNotice(message);
        } else if (message) {
            setRemoveError(message);
        } else {
            setToRemove(null);
        }
    };

    const showRegister = state.status === 'ready' && !bundle;

    return (
        <>
            <PageHeader
                title="Terminals"
                subtitle="BLE terminals at the resources: register, deactivate for maintenance, or remove when lost or compromised."
                action={showRegister && !showForm && (
                    <Button onClick={() => { setShowForm(true); setNotice(null); }}><Plus aria-hidden="true" />Register terminal</Button>
                )}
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
            {bundle && <BundleCard bundle={bundle} onDone={() => setBundle(null)} />}
            {showRegister && showForm && (
                <RegisterForm
                    data={state.data}
                    onCancel={() => setShowForm(false)}
                    onRegistered={(b) => { setShowForm(false); setBundle(b); reload(); }}
                />
            )}

            {state.status === 'loading' && <LoadingView label="Loading terminals…" rows={2} />}
            {state.status === 'error' && (
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            )}
            {state.status === 'ready' && state.data.terminals.length === 0 && (
                <EmptyView message="No terminals registered" text="Register the first terminal with its public key." />
            )}
            {state.status === 'ready' && state.data.terminals.length > 0 && (
                <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                    <Table>
                        <TableHeader className="bg-muted/60">
                            <TableRow>
                                <TableHead className="px-4">Terminal</TableHead>
                                <TableHead>Resource</TableHead>
                                <TableHead>Status</TableHead>
                                <TableHead className="text-right">Last event</TableHead>
                                <TableHead>Last sync</TableHead>
                                <TableHead>Key fingerprint</TableHead>
                                <TableHead>Registered</TableHead>
                                <TableHead className="px-4">Actions</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {state.data.terminals.map((t) => (
                                <TableRow key={t.id} className="h-14">
                                    <TableCell className="px-4 text-muted-foreground tabular-nums">#{t.id}</TableCell>
                                    <TableCell className="font-medium">{t.resourceName}</TableCell>
                                    <TableCell><TerminalStatusBadge status={t.status} /></TableCell>
                                    <TableCell className="text-right tabular-nums">{t.lastEventNumber ?? '—'}</TableCell>
                                    <TableCell>{t.lastReceiptAt ? formatInstant(t.lastReceiptAt) : 'Never'}</TableCell>
                                    <TableCell><code className="text-xs">{t.publicKeyFingerprint}</code></TableCell>
                                    <TableCell>{formatInstant(t.createdAt)}</TableCell>
                                    <TableCell className="px-4">
                                        {t.status !== 'REMOVED' && (
                                            <div className="flex gap-2">
                                                <Button
                                                    variant="outline"
                                                    size="sm"
                                                    disabled={pending !== null}
                                                    aria-label={`${t.status === 'ACTIVE' ? 'Deactivate' : 'Activate'} terminal #${t.id}`}
                                                    onClick={() => void toggle(t)}
                                                >
                                                    {t.status === 'ACTIVE' ? 'Deactivate' : 'Activate'}
                                                </Button>
                                                <Button
                                                    variant="outline"
                                                    size="sm"
                                                    disabled={pending !== null}
                                                    aria-label={`Remove terminal #${t.id}`}
                                                    onClick={() => { setRemoveError(null); setNotice(null); setToRemove(t); }}
                                                >
                                                    Remove
                                                </Button>
                                            </div>
                                        )}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
                </div>
            )}

            {toRemove && (
                <ConfirmDialog
                    title={`Remove terminal #${toRemove.id}?`}
                    description="Only for a lost or compromised terminal. This is final and cannot be undone."
                    confirmLabel="Yes, remove terminal"
                    dismissLabel="Keep terminal"
                    destructive
                    busy={pending !== null}
                    error={removeError}
                    onConfirm={() => void confirmRemove()}
                    onDismiss={() => setToRemove(null)}
                >
                    <Alert role="note" className="border-warning-foreground/30 bg-warning">
                        <AlertTriangle aria-hidden="true" />
                        <AlertTitle>Removing is permanent</AlertTitle>
                        <AlertDescription className="text-foreground/80">
                            <p>
                                No more tickets are issued for {toRemove.resourceName}, and receipts from this terminal are rejected
                                from now on. A replacement must be registered as a new terminal.
                            </p>
                        </AlertDescription>
                    </Alert>
                </ConfirmDialog>
            )}
        </>
    );
}
