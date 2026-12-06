import { ArrowLeft, Plus, Radio, Trash2 } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { toast } from 'sonner';
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute';
import { PageHeader } from '@/components/PageHeader';
import { ErrorView, LoadingView } from '@/components/StateViews';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { useLoad } from '@/hooks/useLoad';
import { adminService } from '@/services/adminService';
import { messageForError } from '@/services/errorMessages';
import type {
    AdminResourceDetails, DayName, ResourceRequest, ResourceType, WindowRole,
} from '@/services/types';
import { selectClass } from '@/utils/adminFilters';

const DAYS: { value: DayName; label: string }[] = [
    { value: 'MONDAY', label: 'Monday' },
    { value: 'TUESDAY', label: 'Tuesday' },
    { value: 'WEDNESDAY', label: 'Wednesday' },
    { value: 'THURSDAY', label: 'Thursday' },
    { value: 'FRIDAY', label: 'Friday' },
    { value: 'SATURDAY', label: 'Saturday' },
    { value: 'SUNDAY', label: 'Sunday' },
];
const ROLES: { value: WindowRole; label: string }[] = [
    { value: 'STUDENT', label: 'Students' },
    { value: 'STAFF', label: 'Staff' },
];
const ADMIN_ERRORS = { FORBIDDEN: ADMIN_ONLY_MESSAGE, NOT_FOUND: 'This resource no longer exists.' };
const NAME_MAX = 100;
const TEXT_MAX = 255;

interface WindowRow {
    key: number;
    dayOfWeek: DayName;
    start: string;
    end: string;
    permittedRole: WindowRole;
}

interface Values {
    name: string;
    description: string;
    type: ResourceType;
    position: string;
    price: string;
    windows: WindowRow[];
}

let nextKey = 1;
const newRow = (row: Partial<WindowRow> = {}): WindowRow => ({
    key: nextKey++, dayOfWeek: 'MONDAY', start: '08:00', end: '18:00', permittedRole: 'STUDENT', ...row,
});

const EMPTY: Values = { name: '', description: '', type: 'FIXED', position: '', price: '0.00', windows: [] };

function toValues(r: AdminResourceDetails): Values {
    return {
        name: r.name,
        description: r.description ?? '',
        type: r.type,
        position: r.position ?? '',
        price: r.pricePerHour,
        windows: r.windows.map((w) => newRow(w)),
    };
}

const minutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));

/** Problems the form can find on its own; the backend checks everything again (grid, roles, overlaps). */
function validate(v: Values): { fields: Partial<Record<'name' | 'price' | 'description' | 'position', string>>; windows: string | null } {
    const fields: Partial<Record<'name' | 'price' | 'description' | 'position', string>> = {};
    const name = v.name.trim();
    if (!name) fields.name = 'Enter a name.';
    else if (name.length > NAME_MAX) fields.name = `The name must be at most ${NAME_MAX} characters.`;
    if (v.description.trim().length > TEXT_MAX) fields.description = `The description must be at most ${TEXT_MAX} characters.`;
    if (v.position.trim().length > TEXT_MAX) fields.position = `The position must be at most ${TEXT_MAX} characters.`;
    if (!/^\d+(\.\d{1,2})?$/.test(v.price.trim())) fields.price = 'Enter a price of 0 or more with at most 2 decimals, e.g. 12.50.';

    let windows: string | null = null;
    for (const [i, w] of v.windows.entries()) {
        if (!w.start || !w.end) { windows = `Window ${i + 1}: enter a start and an end time.`; break; }
        if (minutes(w.start) >= minutes(w.end)) { windows = `Window ${i + 1}: the start must be before the end.`; break; }
    }
    for (let i = 0; !windows && i < v.windows.length; i++) {
        for (let j = i + 1; !windows && j < v.windows.length; j++) {
            const a = v.windows[i];
            const b = v.windows[j];
            if (a.dayOfWeek === b.dayOfWeek && a.permittedRole === b.permittedRole
                && minutes(a.start) < minutes(b.end) && minutes(b.start) < minutes(a.end)) {
                windows = `Windows ${i + 1} and ${j + 1} overlap for the same role on the same day.`;
            }
        }
    }
    return { fields, windows };
}

function toRequest(v: Values): ResourceRequest {
    return {
        name: v.name.trim(),
        description: v.description.trim() || null,
        type: v.type,
        position: v.position.trim() || null,
        pricePerHour: v.price.trim(),
        windows: v.windows.map(({ dayOfWeek, start, end, permittedRole }) => ({ dayOfWeek, start, end, permittedRole })),
    };
}

function FieldError({ id, text }: { id: string; text?: string }) {
    return text ? <p id={id} className="text-sm text-destructive">{text}</p> : null;
}

function ResourceForm({ resource }: { resource: AdminResourceDetails | null }) {
    const navigate = useNavigate();
    const [values, setValues] = useState<Values>(resource ? toValues(resource) : EMPTY);
    const [errors, setErrors] = useState<ReturnType<typeof validate>>({ fields: {}, windows: null });
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const submitting = useRef(false);

    const set = <K extends keyof Values>(key: K, value: Values[K]) => setValues((v) => ({ ...v, [key]: value }));
    const setRow = (key: number, patch: Partial<WindowRow>) =>
        setValues((v) => ({ ...v, windows: v.windows.map((w) => (w.key === key ? { ...w, ...patch } : w)) }));

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (submitting.current) return;
        const found = validate(values);
        setErrors(found);
        setError(null);
        if (Object.keys(found.fields).length > 0 || found.windows) return;
        submitting.current = true;
        setBusy(true);
        try {
            const request = toRequest(values);
            if (resource) {
                await adminService.updateResource(resource.id, request);
                toast.success(`${request.name} saved. The new price only applies to new bookings.`);
            } else {
                await adminService.createResource(request);
                toast.success(`${request.name} created.`);
            }
            navigate('/admin/resources');
        } catch (err) {
            setError(messageForError(err, ADMIN_ERRORS));
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    return (
        <form noValidate onSubmit={(e) => void submit(e)} aria-label={resource ? 'Edit resource' : 'New resource'} className="flex flex-col gap-6">
            <Card>
                <CardHeader>
                    <CardTitle>Details</CardTitle>
                </CardHeader>
                <CardContent className="grid gap-4 md:grid-cols-2">
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="resource-name">Name</Label>
                        <Input
                            id="resource-name"
                            value={values.name}
                            maxLength={NAME_MAX + 50}
                            aria-invalid={!!errors.fields.name}
                            aria-describedby={errors.fields.name ? 'resource-name-error' : undefined}
                            onChange={(e) => set('name', e.target.value)}
                        />
                        <FieldError id="resource-name-error" text={errors.fields.name} />
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="resource-type">Type</Label>
                        <select id="resource-type" className={selectClass} value={values.type} onChange={(e) => set('type', e.target.value as ResourceType)}>
                            <option value="FIXED">Fixed</option>
                            <option value="MOBILE">Mobile</option>
                        </select>
                    </div>
                    <div className="flex flex-col gap-2 md:col-span-2">
                        <Label htmlFor="resource-description">Description</Label>
                        <Input
                            id="resource-description"
                            value={values.description}
                            aria-invalid={!!errors.fields.description}
                            aria-describedby={errors.fields.description ? 'resource-description-error' : undefined}
                            onChange={(e) => set('description', e.target.value)}
                        />
                        <FieldError id="resource-description-error" text={errors.fields.description} />
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="resource-position">Position</Label>
                        <Input
                            id="resource-position"
                            value={values.position}
                            aria-invalid={!!errors.fields.position}
                            aria-describedby={errors.fields.position ? 'resource-position-error' : undefined}
                            onChange={(e) => set('position', e.target.value)}
                        />
                        <FieldError id="resource-position-error" text={errors.fields.position} />
                    </div>
                    <div className="flex flex-col gap-2">
                        <Label htmlFor="resource-price">Price per hour (CHF)</Label>
                        <Input
                            id="resource-price"
                            inputMode="decimal"
                            value={values.price}
                            aria-invalid={!!errors.fields.price}
                            aria-describedby={errors.fields.price ? 'resource-price-error' : 'resource-price-hint'}
                            onChange={(e) => set('price', e.target.value)}
                        />
                        {errors.fields.price
                            ? <FieldError id="resource-price-error" text={errors.fields.price} />
                            : (
                                <p id="resource-price-hint" className="text-sm text-muted-foreground">
                                    {resource ? 'Existing bookings keep their price; a change only applies to new bookings.' : 'Use 0 for free resources.'}
                                </p>
                            )}
                    </div>
                </CardContent>
            </Card>

            <Card>
                <CardHeader>
                    <CardTitle>Bookable hours</CardTitle>
                    <CardDescription>
                        Weekly windows in local time, on the 30-minute grid. Windows of the same role must not overlap on one day.
                        Admins can book in every window. Saving replaces all windows.
                    </CardDescription>
                </CardHeader>
                <CardContent className="flex flex-col gap-3">
                    {values.windows.length === 0 && (
                        <p className="text-sm text-muted-foreground">No windows: the resource is not shown in the catalog until you add one.</p>
                    )}
                    {values.windows.map((w, i) => (
                        <div key={w.key} role="group" aria-label={`Window ${i + 1}`} className="grid items-end gap-3 sm:grid-cols-[1fr_8rem_8rem_1fr_auto]">
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor={`window-${w.key}-day`}>Day</Label>
                                <select
                                    id={`window-${w.key}-day`}
                                    aria-label={`Window ${i + 1} day`}
                                    className={selectClass}
                                    value={w.dayOfWeek}
                                    onChange={(e) => setRow(w.key, { dayOfWeek: e.target.value as DayName })}
                                >
                                    {DAYS.map((d) => <option key={d.value} value={d.value}>{d.label}</option>)}
                                </select>
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor={`window-${w.key}-start`}>From</Label>
                                <Input
                                    id={`window-${w.key}-start`}
                                    aria-label={`Window ${i + 1} from`}
                                    type="time"
                                    step={1800}
                                    value={w.start}
                                    onChange={(e) => setRow(w.key, { start: e.target.value })}
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor={`window-${w.key}-end`}>To</Label>
                                <Input
                                    id={`window-${w.key}-end`}
                                    aria-label={`Window ${i + 1} to`}
                                    type="time"
                                    step={1800}
                                    value={w.end}
                                    onChange={(e) => setRow(w.key, { end: e.target.value })}
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor={`window-${w.key}-role`}>Role</Label>
                                <select
                                    id={`window-${w.key}-role`}
                                    aria-label={`Window ${i + 1} role`}
                                    className={selectClass}
                                    value={w.permittedRole}
                                    onChange={(e) => setRow(w.key, { permittedRole: e.target.value as WindowRole })}
                                >
                                    {ROLES.map((r) => <option key={r.value} value={r.value}>{r.label}</option>)}
                                </select>
                            </div>
                            <Button
                                type="button"
                                variant="outline"
                                size="icon"
                                aria-label={`Remove window ${i + 1}`}
                                onClick={() => setValues((v) => ({ ...v, windows: v.windows.filter((x) => x.key !== w.key) }))}
                            >
                                <Trash2 aria-hidden="true" />
                            </Button>
                        </div>
                    ))}
                    {errors.windows && <p role="alert" className="text-sm text-destructive">{errors.windows}</p>}
                    <div>
                        <Button
                            type="button"
                            variant="outline"
                            onClick={() => setValues((v) => ({ ...v, windows: [...v.windows, newRow()] }))}
                        >
                            <Plus aria-hidden="true" />Add window
                        </Button>
                    </div>
                </CardContent>
            </Card>

            {error && (
                <Alert variant="destructive" className="border-danger-foreground/25 bg-danger">
                    <AlertDescription className="text-danger-foreground">{error}</AlertDescription>
                </Alert>
            )}
            <div className="flex flex-wrap gap-2">
                <Button type="submit" disabled={busy}>{busy ? 'Please wait…' : resource ? 'Save changes' : 'Create resource'}</Button>
                <Button asChild variant="outline"><Link to="/admin/resources">Cancel</Link></Button>
            </div>
        </form>
    );
}

function BackLink() {
    return (
        <Link to="/admin/resources" className="mb-1 inline-flex items-center gap-1 rounded-sm text-sm font-medium text-muted-foreground hover:text-foreground">
            <ArrowLeft className="size-4" aria-hidden="true" />
            All resources
        </Link>
    );
}

function EditResource({ id }: { id: string }) {
    const { state, reload } = useLoad((signal) => adminService.getResource(id, signal), `resource-${id}`);
    if (state.status === 'loading') return <LoadingView label="Loading resource…" rows={2} />;
    if (state.status === 'error') {
        return (
            <>
                <BackLink />
                <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />
            </>
        );
    }
    const r = state.data;
    return (
        <>
            <PageHeader
                title={`Edit ${r.name}`}
                back={<BackLink />}
                meta={
                    <p className="mt-2 flex flex-wrap items-center gap-3 text-sm text-muted-foreground">
                        <Badge variant={r.status === 'ACTIVE' ? 'success' : 'secondary'}>{r.status === 'ACTIVE' ? 'Active' : 'Inactive'}</Badge>
                        <Link to="/admin/terminals" className="inline-flex items-center gap-1.5 underline-offset-2 hover:underline">
                            <Radio className="size-4" aria-hidden="true" />
                            {r.terminal ? `Terminal #${r.terminal.id} (${r.terminal.status.toLowerCase()}) · Manage terminals` : 'No terminal · Manage terminals'}
                        </Link>
                    </p>
                }
            />
            <ResourceForm resource={r} />
        </>
    );
}

/** Admin → Resources → New or Edit (FR-03.01). */
export function AdminResourceFormPage() {
    const { id } = useParams();
    if (id) return <EditResource key={id} id={id} />;
    return (
        <>
            <PageHeader title="New resource" back={<BackLink />} subtitle="A new resource is active right away. Register its terminal afterwards." />
            <ResourceForm resource={null} />
        </>
    );
}
