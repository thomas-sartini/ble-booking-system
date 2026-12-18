import { FileUp, MailPlus, Pencil } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { FilterField, Pagination } from '@/components/AdminList';
import { BulkInviteDialog } from '@/components/BulkInviteDialog';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useAuth } from '@/context/AuthContext';
import { useLoad } from '@/hooks/useLoad';
import { adminService } from '@/services/adminService';
import { messageForError } from '@/services/errorMessages';
import type { AccountStatus, AdminUser, AdminUserFilter, Invitation, Role } from '@/services/types';
import { selectClass } from '@/utils/adminFilters';
import { ROLE_LABEL, ROLE_VALUES } from '@/utils/roles';
import { formatInstant } from '@/utils/week';

const ADMIN_ERRORS = { FORBIDDEN: ADMIN_ONLY_MESSAGE, NOT_FOUND: 'This entry no longer exists. The list has been refreshed.' };

const STATUS: Record<AccountStatus, { label: string; variant: 'success' | 'secondary' | 'info' }> = {
    ACTIVE: { label: 'Active', variant: 'success' },
    DEACTIVATED: { label: 'Deactivated', variant: 'secondary' },
    INVITED: { label: 'Invited', variant: 'info' },
};

interface Draft {
    q: string;
    role: '' | Role;
    status: '' | AccountStatus;
}
const EMPTY: Draft = { q: '', role: '', status: '' };

const fullName = (u: AdminUser) => `${u.firstName} ${u.lastName}`;

function Notice({ message }: { message: string }) {
    return (
        <Alert variant="destructive" role="alert" className="mb-4 border-danger-foreground/25 bg-danger">
            <AlertDescription className="text-danger-foreground">{message}</AlertDescription>
        </Alert>
    );
}

function RoleSelect({ id, value, onChange }: { id: string; value: Role; onChange: (role: Role) => void }) {
    return (
        <select id={id} className={selectClass} value={value} onChange={(e) => onChange(e.target.value as Role)}>
            {ROLE_VALUES.map((r) => <option key={r} value={r}>{ROLE_LABEL[r]}</option>)}
        </select>
    );
}

/** Admin → Users (FR-01.01, FR-01.03): accounts with filter, edit and deactivate; invite people; open invitations. */
export function AdminUsersPage() {
    const { user: me } = useAuth();
    const [draft, setDraft] = useState<Draft>(EMPTY);
    const [filter, setFilter] = useState<AdminUserFilter>({});
    const [page, setPage] = useState(0);
    const users = useLoad((signal) => adminService.listUsers(filter, page, signal), JSON.stringify({ filter, page }));
    const [invitationPage, setInvitationPage] = useState(0);
    const invitations = useLoad((signal) => adminService.listInvitations(invitationPage, signal), String(invitationPage));

    const [notice, setNotice] = useState<string | null>(null);
    const [dialogError, setDialogError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const submitting = useRef(false);

    const [toEdit, setToEdit] = useState<AdminUser | null>(null);
    const [editDraft, setEditDraft] = useState({ firstName: '', lastName: '', role: 'STUDENT' as Role });
    const [toDeactivate, setToDeactivate] = useState<AdminUser | null>(null);
    const [inviting, setInviting] = useState(false);
    const [bulkInviting, setBulkInviting] = useState(false);
    const [inviteDraft, setInviteDraft] = useState({ email: '', role: 'STUDENT' as Role });
    const [toRevoke, setToRevoke] = useState<Invitation | null>(null);

    const apply = (e: FormEvent) => {
        e.preventDefault();
        setFilter({ q: draft.q.trim() || undefined, role: draft.role || undefined, status: draft.status || undefined });
        setPage(0);
    };
    const filtered = Object.values(filter).some((v) => v !== undefined);
    const reset = () => {
        setDraft(EMPTY);
        setFilter({});
        setPage(0);
    };

    /** Runs a change once at a time. Returns an error text, or null when it worked. */
    const run = async (action: () => Promise<void>): Promise<string | null> => {
        if (submitting.current) return null;
        submitting.current = true;
        setBusy(true);
        setNotice(null);
        try {
            await action();
            return null;
        } catch (err) {
            const message = messageForError(err, ADMIN_ERRORS);
            if (message === ADMIN_ERRORS.NOT_FOUND) {
                users.reload();
                invitations.reload();
            }
            return message;
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    const openEdit = (u: AdminUser) => {
        setDialogError(null);
        setNotice(null);
        setEditDraft({ firstName: u.firstName, lastName: u.lastName, role: u.role });
        setToEdit(u);
    };
    const saveEdit = async () => {
        if (!toEdit) return;
        const firstName = editDraft.firstName.trim();
        const lastName = editDraft.lastName.trim();
        if (!firstName || !lastName) return setDialogError('First and last name are required.');
        setDialogError(null);
        const message = await run(async () => {
            await adminService.updateUser(toEdit.id, { firstName, lastName, role: editDraft.role });
            toast.success(`${fullName({ ...toEdit, firstName, lastName })} was updated.`);
            users.reload();
        });
        if (message === ADMIN_ERRORS.NOT_FOUND) {
            setToEdit(null);
            setNotice(message);
        } else if (message) {
            setDialogError(message);
        } else {
            setToEdit(null);
        }
    };

    const confirmDeactivate = async () => {
        if (!toDeactivate) return;
        setDialogError(null);
        const message = await run(async () => {
            await adminService.updateUser(toDeactivate.id, { status: 'DEACTIVATED' });
            toast.success(`${fullName(toDeactivate)} was deactivated and signed out everywhere.`);
            users.reload();
        });
        if (message === ADMIN_ERRORS.NOT_FOUND) {
            setToDeactivate(null);
            setNotice(message);
        } else if (message) {
            setDialogError(message);
        } else {
            setToDeactivate(null);
        }
    };

    const reactivate = async (u: AdminUser) => {
        const message = await run(async () => {
            await adminService.updateUser(u.id, { status: 'ACTIVE' });
            toast.success(`${fullName(u)} is active again.`);
            users.reload();
        });
        if (message) setNotice(message);
    };

    const sendInvitation = async () => {
        const email = inviteDraft.email.trim();
        if (!/^\S+@\S+\.\S+$/.test(email)) return setDialogError('Please enter a valid email address.');
        setDialogError(null);
        const message = await run(async () => {
            const created = await adminService.createInvitation(email, inviteDraft.role);
            toast.success(`Invitation for ${created.email} created. The email is on its way.`);
            setInvitationPage(0);
            invitations.reload();
        });
        if (message) setDialogError(message);
        else setInviting(false);
    };

    const confirmRevoke = async () => {
        if (!toRevoke) return;
        setDialogError(null);
        const message = await run(async () => {
            await adminService.revokeInvitation(toRevoke.id);
            toast.success(`The invitation for ${toRevoke.email} was revoked.`);
            invitations.reload();
        });
        if (message === ADMIN_ERRORS.NOT_FOUND) {
            setToRevoke(null);
            setNotice(message);
        } else if (message) {
            setDialogError(message);
        } else {
            setToRevoke(null);
        }
    };

    return (
        <>
            <PageHeader
                title="Users"
                subtitle="Accounts, roles and invitations. Accounts are deactivated, never deleted, so the booking history stays."
                action={
                    <div className="flex flex-wrap gap-2">
                        <Button variant="outline" onClick={() => { setNotice(null); setBulkInviting(true); }}>
                            <FileUp aria-hidden="true" />Import CSV
                        </Button>
                        <Button onClick={() => { setDialogError(null); setNotice(null); setInviteDraft({ email: '', role: 'STUDENT' }); setInviting(true); }}>
                            <MailPlus aria-hidden="true" />Invite user
                        </Button>
                    </div>
                }
            />
            <form onSubmit={apply} aria-label="Filter users" className="mb-5 rounded-xl border bg-card p-4 shadow-xs">
                <div className="grid gap-4 sm:grid-cols-3">
                    <FilterField id="users-search" label="Search">
                        <Input id="users-search" placeholder="Name, username or email" value={draft.q} onChange={(e) => setDraft((d) => ({ ...d, q: e.target.value }))} />
                    </FilterField>
                    <FilterField id="users-role" label="Role">
                        <select id="users-role" className={selectClass} value={draft.role} onChange={(e) => setDraft((d) => ({ ...d, role: e.target.value as Draft['role'] }))}>
                            <option value="">Any role</option>
                            {ROLE_VALUES.map((r) => <option key={r} value={r}>{ROLE_LABEL[r]}</option>)}
                        </select>
                    </FilterField>
                    <FilterField id="users-status" label="Status">
                        <select id="users-status" className={selectClass} value={draft.status} onChange={(e) => setDraft((d) => ({ ...d, status: e.target.value as Draft['status'] }))}>
                            <option value="">Any status</option>
                            <option value="ACTIVE">Active</option>
                            <option value="DEACTIVATED">Deactivated</option>
                        </select>
                    </FilterField>
                </div>
                <div className="mt-4 flex gap-2">
                    <Button type="submit">Apply filters</Button>
                    <Button type="button" variant="ghost" onClick={reset}>Reset</Button>
                </div>
            </form>

            {notice && <Notice message={notice} />}
            {users.state.status === 'loading' && <LoadingView label="Loading users…" rows={3} />}
            {users.state.status === 'error' && (
                <ErrorView message={users.state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : users.state.message} code={users.state.code} onRetry={users.reload} />
            )}
            {users.state.status === 'ready' && users.state.data.items.length === 0 && (
                <EmptyView
                    message="No users"
                    text={filtered ? 'No user matches these filters.' : 'Invite the first user.'}
                    action={filtered ? { label: 'Reset filters', onClick: reset } : undefined}
                />
            )}
            {users.state.status === 'ready' && users.state.data.items.length > 0 && (
                <>
                    <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                        <Table>
                            <TableHeader className="bg-muted/60">
                                <TableRow>
                                    <TableHead className="px-4">Name</TableHead>
                                    <TableHead>Email</TableHead>
                                    <TableHead>Role</TableHead>
                                    <TableHead>Status</TableHead>
                                    <TableHead className="px-4">Actions</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {users.state.data.items.map((u) => (
                                    <TableRow key={u.id} className="h-14">
                                        <TableCell className="px-4">
                                            <span className="font-medium">{fullName(u)}</span>
                                            {u.username && <span className="block text-xs text-muted-foreground">@{u.username}</span>}
                                        </TableCell>
                                        <TableCell>{u.email}</TableCell>
                                        <TableCell>{ROLE_LABEL[u.role]}</TableCell>
                                        <TableCell><Badge variant={STATUS[u.status].variant}>{STATUS[u.status].label}</Badge></TableCell>
                                        <TableCell className="px-4">
                                            <div className="flex gap-2">
                                                <Button variant="outline" size="sm" disabled={busy} aria-label={`Edit ${fullName(u)}`} onClick={() => openEdit(u)}>
                                                    <Pencil aria-hidden="true" />Edit
                                                </Button>
                                                {u.status === 'DEACTIVATED' ? (
                                                    <Button variant="outline" size="sm" disabled={busy} aria-label={`Reactivate ${fullName(u)}`} onClick={() => reactivate(u)}>
                                                        Reactivate
                                                    </Button>
                                                ) : (
                                                    <Button
                                                        variant="outline"
                                                        size="sm"
                                                        disabled={busy || u.id === me?.id}
                                                        title={u.id === me?.id ? 'You cannot deactivate your own account.' : undefined}
                                                        aria-label={`Deactivate ${fullName(u)}`}
                                                        onClick={() => { setDialogError(null); setNotice(null); setToDeactivate(u); }}
                                                    >
                                                        Deactivate
                                                    </Button>
                                                )}
                                            </div>
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                    <Pagination page={page} size={users.state.data.size} total={users.state.data.total} noun={['user', 'users']} onPage={setPage} />
                </>
            )}

            <section aria-labelledby="open-invitations" className="mt-10">
                <h2 id="open-invitations" className="mb-1 text-xl font-medium tracking-tight">Open invitations</h2>
                <p className="mb-4 text-sm text-muted-foreground">Links that were sent but not used yet. They expire after 72 hours.</p>
                {invitations.state.status === 'loading' && <LoadingView label="Loading invitations…" rows={2} />}
                {invitations.state.status === 'error' && (
                    <ErrorView message={invitations.state.message} code={invitations.state.code} onRetry={invitations.reload} />
                )}
                {invitations.state.status === 'ready' && invitations.state.data.items.length === 0 && (
                    <EmptyView message="No open invitations" text="Invited people show up here until they register." />
                )}
                {invitations.state.status === 'ready' && invitations.state.data.items.length > 0 && (
                    <>
                        <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
                            <Table aria-label="Open invitations">
                                <TableHeader className="bg-muted/60">
                                    <TableRow>
                                        <TableHead className="px-4">Email</TableHead>
                                        <TableHead>Role</TableHead>
                                        <TableHead>Sent</TableHead>
                                        <TableHead>Expires</TableHead>
                                        <TableHead className="px-4">Actions</TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {invitations.state.data.items.map((i) => (
                                        <TableRow key={i.id} className="h-14">
                                            <TableCell className="px-4">{i.email}</TableCell>
                                            <TableCell>{ROLE_LABEL[i.role]}</TableCell>
                                            <TableCell>{formatInstant(i.createdAt)}</TableCell>
                                            <TableCell>{formatInstant(i.expiresAt)}</TableCell>
                                            <TableCell className="px-4">
                                                <Button variant="outline" size="sm" disabled={busy} aria-label={`Revoke invitation for ${i.email}`} onClick={() => { setDialogError(null); setNotice(null); setToRevoke(i); }}>
                                                    Revoke
                                                </Button>
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                        <Pagination page={invitationPage} size={invitations.state.data.size} total={invitations.state.data.total} noun={['invitation', 'invitations']} onPage={setInvitationPage} />
                    </>
                )}
            </section>

            {toEdit && (
                <ConfirmDialog
                    title={`Edit ${fullName(toEdit)}`}
                    description={toEdit.email}
                    confirmLabel="Save"
                    busy={busy}
                    error={dialogError}
                    onConfirm={saveEdit}
                    onDismiss={() => setToEdit(null)}
                >
                    <div className="grid gap-4 sm:grid-cols-2">
                        <div className="flex flex-col gap-2">
                            <Label htmlFor="edit-first-name">First name</Label>
                            <Input id="edit-first-name" value={editDraft.firstName} onChange={(e) => setEditDraft((d) => ({ ...d, firstName: e.target.value }))} />
                        </div>
                        <div className="flex flex-col gap-2">
                            <Label htmlFor="edit-last-name">Last name</Label>
                            <Input id="edit-last-name" value={editDraft.lastName} onChange={(e) => setEditDraft((d) => ({ ...d, lastName: e.target.value }))} />
                        </div>
                        <div className="flex flex-col gap-2 sm:col-span-2">
                            <Label htmlFor="edit-role">Role</Label>
                            <RoleSelect id="edit-role" value={editDraft.role} onChange={(role) => setEditDraft((d) => ({ ...d, role }))} />
                        </div>
                    </div>
                </ConfirmDialog>
            )}
            {toDeactivate && (
                <ConfirmDialog
                    title={`Deactivate ${fullName(toDeactivate)}?`}
                    description="The account can no longer sign in and is signed out everywhere. Bookings stay. You can reactivate it later."
                    confirmLabel="Deactivate"
                    destructive
                    busy={busy}
                    error={dialogError}
                    onConfirm={confirmDeactivate}
                    onDismiss={() => setToDeactivate(null)}
                >
                    <p className="text-sm text-muted-foreground">{toDeactivate.email} · {ROLE_LABEL[toDeactivate.role]}</p>
                </ConfirmDialog>
            )}
            {inviting && (
                <ConfirmDialog
                    title="Invite a user"
                    description="We email a link that is valid for 72 hours and works once. The person chooses a username and a password."
                    confirmLabel="Send invitation"
                    busy={busy}
                    error={dialogError}
                    onConfirm={sendInvitation}
                    onDismiss={() => setInviting(false)}
                >
                    <div className="flex flex-col gap-4">
                        <div className="flex flex-col gap-2">
                            <Label htmlFor="invite-email">Email</Label>
                            <Input id="invite-email" type="email" value={inviteDraft.email} onChange={(e) => setInviteDraft((d) => ({ ...d, email: e.target.value }))} />
                        </div>
                        <div className="flex flex-col gap-2">
                            <Label htmlFor="invite-role">Role</Label>
                            <RoleSelect id="invite-role" value={inviteDraft.role} onChange={(role) => setInviteDraft((d) => ({ ...d, role }))} />
                        </div>
                    </div>
                </ConfirmDialog>
            )}
            {bulkInviting && (
                <BulkInviteDialog
                    onInvited={() => { setInvitationPage(0); invitations.reload(); }}
                    onClose={() => setBulkInviting(false)}
                />
            )}
            {toRevoke && (
                <ConfirmDialog
                    title="Revoke this invitation?"
                    description="The link in the email stops working. You can invite the address again."
                    confirmLabel="Revoke invitation"
                    destructive
                    busy={busy}
                    error={dialogError}
                    onConfirm={confirmRevoke}
                    onDismiss={() => setToRevoke(null)}
                >
                    <p className="text-sm text-muted-foreground">{toRevoke.email} · {ROLE_LABEL[toRevoke.role]}</p>
                </ConfirmDialog>
            )}
        </>
    );
}
