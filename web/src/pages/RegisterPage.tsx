import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { PublicPage } from '@/components/PublicPage';
import { LoadingView } from '@/components/StateViews';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { useLoad } from '@/hooks/useLoad';
import { accountService } from '@/services/accountService';
import { messageForError } from '@/services/errorMessages';
import { ROLE_LABEL } from '@/utils/roles';

export const MIN_PASSWORD_LENGTH = 10;

const INVALID_LINK = 'This invitation link is invalid, expired or has already been used. Ask an administrator for a new one.';

function Problem({ message }: { message: string }) {
    return (
        <Alert variant="destructive" role="alert" className="border-danger-foreground/25 bg-danger">
            <AlertDescription className="text-danger-foreground">{message}</AlertDescription>
        </Alert>
    );
}

/** Public page /register?token=… behind the link in the invitation mail: choose username and password. */
export function RegisterPage() {
    const token = useSearchParams()[0].get('token') ?? '';
    const { state } = useLoad((signal) => accountService.getInvitation(token, signal), token);
    const [username, setUsername] = useState('');
    const [firstName, setFirstName] = useState('');
    const [lastName, setLastName] = useState('');
    const [password, setPassword] = useState('');
    const [confirm, setConfirm] = useState('');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [done, setDone] = useState(false);

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (busy) return;
        if (!username.trim() || !firstName.trim() || !lastName.trim()) return setError('Please fill in all fields.');
        if (password.length < MIN_PASSWORD_LENGTH) return setError(`The password must have at least ${MIN_PASSWORD_LENGTH} characters.`);
        if (password !== confirm) return setError('The passwords do not match.');
        setError(null);
        setBusy(true);
        try {
            await accountService.acceptInvitation(token, {
                username: username.trim(), firstName: firstName.trim(), lastName: lastName.trim(), password,
            });
            setDone(true);
        } catch (err) {
            setError(messageForError(err));
        } finally {
            setBusy(false);
        }
    };

    if (done) {
        return (
            <PublicPage title="Account created" description="You can sign in now.">
                <Button asChild size="lg"><Link to="/login">Go to sign in</Link></Button>
            </PublicPage>
        );
    }
    if (!token || (state.status === 'error' && state.code === 'INVITATION_INVALID')) {
        return <PublicPage title="Invitation not valid"><Problem message={INVALID_LINK} /></PublicPage>;
    }
    if (state.status === 'loading') {
        return <PublicPage title="Create your account"><LoadingView label="Checking your invitation…" rows={2} /></PublicPage>;
    }
    if (state.status === 'error') {
        return <PublicPage title="Create your account"><Problem message={state.message} /></PublicPage>;
    }

    return (
        <PublicPage
            title="Create your account"
            description={<>You are invited as <strong>{ROLE_LABEL[state.data.role]}</strong>. Choose a username and a password.</>}
        >
            {error && <Problem message={error} />}
            <form onSubmit={submit} className="flex flex-col gap-5" noValidate>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="register-email">Email</Label>
                    <Input id="register-email" type="email" value={state.data.email} readOnly className="h-10" />
                </div>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="register-username">Username</Label>
                    <Input id="register-username" autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} className="h-10" />
                </div>
                <div className="grid gap-5 sm:grid-cols-2">
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="register-first-name">First name</Label>
                        <Input id="register-first-name" autoComplete="given-name" value={firstName} onChange={(e) => setFirstName(e.target.value)} className="h-10" />
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="register-last-name">Last name</Label>
                        <Input id="register-last-name" autoComplete="family-name" value={lastName} onChange={(e) => setLastName(e.target.value)} className="h-10" />
                    </div>
                </div>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="register-password">Password</Label>
                    <Input id="register-password" type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} className="h-10" />
                    <p className="text-xs text-muted-foreground">At least {MIN_PASSWORD_LENGTH} characters.</p>
                </div>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="register-confirm">Repeat password</Label>
                    <Input id="register-confirm" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} className="h-10" />
                </div>
                <Button type="submit" size="lg" disabled={busy}>{busy ? 'Creating account…' : 'Create account'}</Button>
            </form>
        </PublicPage>
    );
}
