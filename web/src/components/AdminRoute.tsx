import { Outlet } from 'react-router-dom';
import { ErrorView } from '@/components/StateViews';
import { useAuth } from '@/context/AuthContext';

export const ADMIN_ONLY_MESSAGE = 'This page is only available to administrators.';

/**
 * Admin pages (docs/architecture/web.md). Other roles see "Access denied" instead of the page; the backend
 * enforces the role as well and answers 403.
 */
export function AdminRoute() {
    const { user } = useAuth();
    if (user?.role !== 'ADMIN') return <ErrorView message={ADMIN_ONLY_MESSAGE} code="FORBIDDEN" />;
    return <Outlet />;
}
