import { Ban, Check, X } from 'lucide-react';
import { useRef, useState } from 'react';
import { toast } from 'sonner';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertAction, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useLoad } from '@/hooks/useLoad';
import { ApiError } from '@/services/apiClient';
import { deviceService } from '@/services/deviceService';
import { messageForError } from '@/services/errorMessages';
import type { Device } from '@/services/types';
import { formatInstant } from '@/utils/week';

const DEVICE_GONE = 'This device no longer exists. The list has been refreshed.';

/** Account → My devices (docs/architecture/web.md): the caller's device keys, with "Block" (DELETE /devices/{id}). */
export function DevicesPage() {
    const { state, reload } = useLoad((signal) => deviceService.listDevices(signal), 'devices');
    const [toBlock, setToBlock] = useState<Device | null>(null);
    const [busy, setBusy] = useState(false);
    const [blockError, setBlockError] = useState<string | null>(null);
    const [notice, setNotice] = useState<string | null>(null);
    const submitting = useRef(false);

    const confirmBlock = async () => {
        if (!toBlock || submitting.current) return;
        submitting.current = true;
        setBusy(true);
        setBlockError(null);
        try {
            await deviceService.revokeDevice(toBlock.id);
            toast.success(`${toBlock.name} has been blocked.`);
            setToBlock(null);
            reload();
        } catch (err) {
            if (err instanceof ApiError && err.code === 'NOT_FOUND') {
                // The list is out of date: close, explain, refresh.
                setToBlock(null);
                setNotice(DEVICE_GONE);
                reload();
            } else {
                setBlockError(messageForError(err));
            }
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <>
            <PageHeader
                title="My devices"
                subtitle="Phones registered in the app for check-in at the terminals. Block a device you lost or no longer use."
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
            {state.status === 'loading' && <LoadingView label="Loading devices…" rows={2} />}
            {state.status === 'error' && <ErrorView message={state.message} code={state.code} onRetry={reload} />}
            {state.status === 'ready' && state.data.length === 0 && (
                <EmptyView message="No devices registered" text="Sign in to the mobile app to register this phone for check-in." />
            )}
            {state.status === 'ready' && state.data.length > 0 && (
                <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                    <Table>
                        <TableHeader className="bg-muted/60">
                            <TableRow>
                                <TableHead className="px-4">Name</TableHead>
                                <TableHead>Registered</TableHead>
                                <TableHead>Status</TableHead>
                                <TableHead className="px-4">Actions</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {state.data.map((d) => (
                                <TableRow key={d.id} className="h-14">
                                    <TableCell className="px-4 font-medium">{d.name}</TableCell>
                                    <TableCell>{formatInstant(d.createdAt)}</TableCell>
                                    <TableCell>
                                        {d.revokedAt ? (
                                            <span className="flex flex-wrap items-center gap-2">
                                                <Badge variant="secondary"><Ban aria-hidden="true" />Blocked</Badge>
                                                <span className="text-sm text-muted-foreground">since {formatInstant(d.revokedAt)}</span>
                                            </span>
                                        ) : (
                                            <Badge variant="success"><Check aria-hidden="true" />Active</Badge>
                                        )}
                                    </TableCell>
                                    <TableCell className="px-4">
                                        {!d.revokedAt && (
                                            <Button
                                                variant="outline"
                                                size="sm"
                                                aria-label={`Block ${d.name}`}
                                                onClick={() => { setBlockError(null); setNotice(null); setToBlock(d); }}
                                            >
                                                Block
                                            </Button>
                                        )}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
                </div>
            )}

            {toBlock && (
                <ConfirmDialog
                    title="Block this device?"
                    description="The device can no longer check in. To use it again, register it again in the app."
                    confirmLabel="Yes, block device"
                    dismissLabel="Keep device"
                    destructive
                    busy={busy}
                    error={blockError}
                    onConfirm={() => void confirmBlock()}
                    onDismiss={() => setToBlock(null)}
                >
                    <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
                        <dt className="text-muted-foreground">Device</dt>
                        <dd>{toBlock.name}</dd>
                        <dt className="text-muted-foreground">Registered</dt>
                        <dd>{formatInstant(toBlock.createdAt)}</dd>
                    </dl>
                </ConfirmDialog>
            )}
        </>
    );
}
