import type { ReactNode } from 'react';
import { ThemeToggle } from '@/components/ThemeToggle';
import { Card, CardContent, CardDescription, CardHeader } from '@/components/ui/card';
import { HsluLogo } from '@/components/HsluLogo';
import appLogo from '@/assets/app-logo.svg';

/** Centered card for the pages that work without a login (register, reset password). Same look as the login page. */
export function PublicPage({ title, description, children }: { title: string; description?: ReactNode; children: ReactNode }) {
    return (
        <div className="flex min-h-svh flex-col items-center px-4 py-8">
            <div className="self-end"><ThemeToggle /></div>
            <main className="flex w-full flex-1 flex-col items-center justify-center">
                <HsluLogo className="mb-6 h-8 w-auto text-foreground" />
                <div className="mb-8 flex items-center gap-3 text-lg font-medium">
                    <img src={appLogo} alt="" className="size-9" />
                    BLE Booking System
                </div>
                <Card className="w-full max-w-115 gap-6 p-2 sm:p-4">
                    <CardHeader>
                        <h1 className="text-2xl font-medium tracking-tight">{title}</h1>
                        {description && <CardDescription>{description}</CardDescription>}
                    </CardHeader>
                    <CardContent className="flex flex-col gap-6">{children}</CardContent>
                </Card>
            </main>
            <footer className="mt-8 text-xs text-muted-foreground">
                University Resource Services · Secure institutional access
            </footer>
        </div>
    );
}
