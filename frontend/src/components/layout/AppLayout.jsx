import { useState } from 'react';
import { Outlet, useLocation, useSearchParams } from 'react-router-dom';
import { Sidebar } from './Sidebar';
import { Header } from './Header';

const PAGE_META = {
  '/dashboard': {
    title: 'Dashboard',
    subtitle: 'Overview of invoice extraction, validation, and approval status',
  },
  '/upload': {
    title: 'Upload Invoice',
    subtitle: 'Submit PDF or image invoices for AI-assisted extraction',
  },
  '/invoices': {
    title: 'Invoice History',
    subtitle: 'Search, filter, and review all submitted council invoices',
  },
};

export function AppLayout() {
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const location = useLocation();
  const [searchParams] = useSearchParams();
  const currentStatus = searchParams.get('status') || '';

  let meta = PAGE_META[location.pathname];
  if (!meta && location.pathname.startsWith('/invoices/')) {
    meta = {
      title: 'Invoice Review',
      subtitle: 'Inspect extracted details, validation issues, and approval status',
    };
  }
  if (!meta) {
    meta = { title: 'InvoiceGuard AI', subtitle: null };
  }

  return (
    <div className="min-h-screen bg-[#F8FAFC]">
      <Sidebar
        currentPathname={location.pathname}
        currentStatus={currentStatus}
        mobileOpen={mobileMenuOpen}
        onCloseMobile={() => setMobileMenuOpen(false)}
      />

      <div className="lg:pl-56">
        <Header
          title={meta.title}
          subtitle={meta.subtitle}
          onOpenMobileMenu={() => setMobileMenuOpen(true)}
        />
        <main className="mx-auto max-w-7xl px-4 py-5 sm:px-6 lg:px-7">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
