import React from 'react';
import { BrowserRouter as Router, Routes, Route, Navigate } from 'react-router-dom';
import { AuthProvider } from './context/AuthContext';
import { ProtectedRoute } from './components/ProtectedRoute';
import { AppLayout } from './components/AppLayout';
import { LoginPage } from './pages/LoginPage';
import { ResourceCatalogPage } from './pages/ResourceCatalogPage';
import { ResourceDetailsPage } from './pages/ResourceDetailsPage';
import { BookingsPage } from './pages/BookingsPage';
import { BookingDetailPage } from './pages/BookingDetailPage';
import { DevicesPage } from './pages/DevicesPage';
import { TerminalsPage } from './pages/TerminalsPage';
import { ReceiptConflictsPage } from './pages/ReceiptConflictsPage';
import { AuditLogPage } from './pages/AuditLogPage';
import { AdminBookingsPage } from './pages/AdminBookingsPage';
import { AdminResourcesPage } from './pages/AdminResourcesPage';
import { AdminResourceFormPage } from './pages/AdminResourceFormPage';
import { AdminUsersPage } from './pages/AdminUsersPage';
import { RegisterPage } from './pages/RegisterPage';
import { ResetPasswordPage } from './pages/ResetPasswordPage';
import { AdminRoute } from './components/AdminRoute';
import { InvoicesPage } from './pages/InvoicesPage';
import { InvoiceDetailPage } from './pages/InvoiceDetailPage';
import { AdminInvoicesPage } from './pages/AdminInvoicesPage';

export const AppRoutes: React.FC = () => (
    <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/register" element={<RegisterPage />} />
        <Route path="/reset-password" element={<ResetPasswordPage />} />

        <Route element={<ProtectedRoute />}>
            <Route element={<AppLayout />}>
                <Route path="/resources" element={<ResourceCatalogPage />} />
                <Route path="/resources/:id" element={<ResourceDetailsPage />} />
                <Route path="/bookings" element={<BookingsPage />} />
                <Route path="/bookings/:id" element={<BookingDetailPage />} />
                <Route path="/invoices" element={<InvoicesPage />} />
                <Route path="/invoices/:id" element={<InvoiceDetailPage />} />
                <Route path="/account/devices" element={<DevicesPage />} />
                <Route element={<AdminRoute />}>
                    <Route path="/admin/resources" element={<AdminResourcesPage />} />
                    <Route path="/admin/resources/new" element={<AdminResourceFormPage />} />
                    <Route path="/admin/resources/:id" element={<AdminResourceFormPage />} />
                    <Route path="/admin/terminals" element={<TerminalsPage />} />
                    <Route path="/admin/receipt-conflicts" element={<ReceiptConflictsPage />} />
                    <Route path="/admin/bookings" element={<AdminBookingsPage />} />
                    <Route path="/admin/users" element={<AdminUsersPage />} />
                    <Route path="/admin/audit-log" element={<AuditLogPage />} />
                    <Route path="/admin/invoices" element={<AdminInvoicesPage />} />
                </Route>
                <Route path="/dashboard" element={<Navigate to="/resources" replace />} />
            </Route>
        </Route>

        <Route path="*" element={<Navigate to="/resources" replace />} />
    </Routes>
);

export function App() {
    return (
        <AuthProvider>
            <Router>
                <AppRoutes />
            </Router>
        </AuthProvider>
    );
}

export default App;
