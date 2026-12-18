import type { ComponentProps } from 'react';
import { Link } from 'react-router-dom';
import appLogo from '@/assets/app-logo.svg';
import { HsluLogo } from '@/components/HsluLogo';
import { NavMain } from '@/components/nav-main';
import { NavUser } from '@/components/nav-user';
import {
    Sidebar, SidebarContent, SidebarFooter, SidebarHeader, SidebarMenu, SidebarMenuButton, SidebarMenuItem,
    useSidebar,
} from '@/components/ui/sidebar';

/** Brand header, navigation and the user menu: the dashboard-01 sidebar, with our entries. */
export function AppSidebar(props: ComponentProps<typeof Sidebar>) {
    const { setOpenMobile } = useSidebar();
    return (
        <Sidebar collapsible="offcanvas" {...props}>
            <SidebarHeader>
                <Link to="/resources" onClick={() => setOpenMobile(false)} className="px-2 pt-2 pb-1 text-foreground">
                    <HsluLogo className="h-6 w-auto" />
                </Link>
                <SidebarMenu>
                    <SidebarMenuItem>
                        <SidebarMenuButton asChild size="lg" className="data-[slot=sidebar-menu-button]:p-1.5!">
                            <Link to="/resources" onClick={() => setOpenMobile(false)}>
                                <img src={appLogo} alt="" className="size-8 shrink-0" />
                                <span className="grid flex-1 text-left leading-tight">
                                    <span className="text-base font-semibold">Booking System</span>
                                    <span className="text-[0.65rem] leading-tight font-normal tracking-wide text-muted-foreground uppercase">
                                        University Resource Services
                                    </span>
                                </span>
                            </Link>
                        </SidebarMenuButton>
                    </SidebarMenuItem>
                </SidebarMenu>
            </SidebarHeader>
            <SidebarContent>
                <NavMain />
            </SidebarContent>
            <SidebarFooter>
                <NavUser />
            </SidebarFooter>
        </Sidebar>
    );
}
