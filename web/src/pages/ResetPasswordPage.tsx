import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { PublicPage } from '@/components/PublicPage';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { accountService } from '@/services/accountService';
import { ApiError } from '@/services/apiClient';
import { messageForError } from '@/services/errorMessages';
import { MIN_PASSWORD_LENGTH } from './RegisterPage';

function Problem({ message }: { message: string }) {
    return (
        <Alert variant="destructive" role="alert" className="border-danger-foreground/25 bg-danger">
            <AlertDescription className="text-danger-foreground">{message}</AlertDescription>
        </Alert>
    );
}

/** Without a token: ask for a reset mail. */
function RequestReset() {
    const [email, setEmail] = useState('');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [sent, setSent] = useState(false);

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (busy) return;
        if (!email.trim()) return setError('Please enter your email address.');
        setError(null);
        setBusy(true);
        try {
            await accountService.requestPasswordReset(email.trim());
            setSent(true);
        } catch (err) {
            setError(messageForError(err));
        } finally {
            setBusy(false);
        }
    };

    if (sent) {
        return (
            <PublicPage title="Check your email">
                <p role="status" className="text-sm text-muted-foreground">
                    If this address is registered, we sent a link to reset the password. It is valid for one hour.
                </p>
                <Button asChild variant="outline"><Link to="/login">Back to sign in</Link></Button>
            </PublicPage>
        );
    }
    return (
        <PublicPage title="Forgot your password?" description="Enter your email address and we send you a link to choose a new password.">
            {error && <Problem message={error} />}
            <form onSubmit={submit} className="flex flex-col gap-5" noValidate>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="reset-email">Email</Label>
                    <Input id="reset-email" type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} className="h-10" />
                </div>
                <Button type="submit" size="lg" disabled={busy}>{busy ? 'Sending…' : 'Send reset link'}</Button>
                <Link to="/login" className="self-center text-sm underline underline-offset-4 hover:text-foreground">Back to sign in</Link>
            </form>
        </PublicPage>
    );
}

/** With a token: choose a new password. */
function ChooseNewPassword({ token }: { token: string }) {
    const [password, setPassword] = useState('');
    const [confirm, setConfirm] = useState('');
    const [error, setError] = useState<string | null>(null);
    const [invalid, setInvalid] = useState(false);
    const [busy, setBusy] = useState(false);
    const [done, setDone] = useState(false);

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (busy) return;
        if (password.length < MIN_PASSWORD_LENGTH) return setError(`The password must have at least ${MIN_PASSWORD_LENGTH} characters.`);
        if (password !== confirm) return setError('The passwords do not match.');
        setError(null);
        setBusy(true);
        try {
            await accountService.resetPassword(token, password);
            setDone(true);
        } catch (err) {
            setError(messageForError(err));
            setInvalid(err instanceof ApiError && err.code === 'RESET_TOKEN_INVALID');
        } finally {
            setBusy(false);
        }
    };

    if (done) {
        return (
            <PublicPage title="Password changed" description="You were signed out everywhere. Sign in with your new password.">
                <Button asChild size="lg"><Link to="/login">Go to sign in</Link></Button>
            </PublicPage>
        );
    }
    return (
        <PublicPage title="Choose a new password">
            {error && <Problem message={error} />}
            {invalid ? (
                <Button asChild size="lg"><Link to="/reset-password">Request a new link</Link></Button>
            ) : (
                <form onSubmit={submit} className="flex flex-col gap-5" noValidate>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="reset-password">New password</Label>
                        <Input id="reset-password" type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} className="h-10" />
                        <p className="text-xs text-muted-foreground">At least {MIN_PASSWORD_LENGTH} characters.</p>
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="reset-confirm">Repeat password</Label>
                        <Input id="reset-confirm" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} className="h-10" />
                    </div>
                    <Button type="submit" size="lg" disabled={busy}>{busy ? 'Saving…' : 'Set password'}</Button>
                </form>
            )}
        </PublicPage>
    );
}

/** Public page /reset-password: request a mail (no token) or set the new password (?token=…). */
export function ResetPasswordPage() {
    const token = useSearchParams()[0].get('token');
    return token ? <ChooseNewPassword token={token} /> : <RequestReset />;
}
