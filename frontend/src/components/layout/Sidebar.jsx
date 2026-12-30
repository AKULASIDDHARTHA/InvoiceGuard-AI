import { NavLink } from 'react-router-dom';
import {
  AlertTriangle,
  CheckCircle2,
  Copy,
  FileText,
  LayoutDashboard,
  ShieldCheck,
  Upload,
  X,
  XCircle,
} from 'lucide-react';

const NAV_ITEMS = [
  { label: 'Dashboard', to: '/dashboard', icon: LayoutDashboard, end: true },
  { label: 'Upload Invoice', to: '/upload', icon: Upload },
  { label: 'All Invoices', to: '/invoices', icon: FileText, matchStatus: '' },
  { label: 'Needs Review', to: '/invoices?status=NEEDS_REVIEW', icon: AlertTriangle, matchStatus: 'NEEDS_REVIEW' },
  { label: 'Approved', to: '/invoices?status=APPROVED', icon: CheckCircle2, matchStatus: 'APPROVED' },
  { label: 'Duplicates', to: '/invoices?status=DUPLICATE', icon: Copy, matchStatus: 'DUPLICATE' },
  { label: 'Rejected', to: '/invoices?status=REJECTED', icon: XCircle, matchStatus: 'REJECTED' },
];

export function Sidebar({ currentPathname, currentStatus, mobileOpen, onCloseMobile }) {
  function isItemActive(item) {
    if (item.to === '/dashboard') {
      return currentPathname === '/dashboard';
    }
    if (item.to === '/upload') {
      return currentPathname === '/upload';
    }
    if (item.matchStatus !== undefined) {
      if (currentPathname !== '/invoices') return false;
      return (currentStatus || '') === item.matchStatus;
    }
    return false;
  }

  const sidebarContent = (
    <div className="flex h-full flex-col bg-[#0F172A] text-slate-200">
      {/* Brand header with shield + document logo */}
      <div className="flex h-16 items-center justify-between border-b border-slate-800 px-4">
        <NavLink
          to="/dashboard"
          onClick={onCloseMobile}
          className="flex items-center gap-3 text-white"
        >
          <div className="relative flex h-9 w-9 items-center justify-center rounded-lg bg-[#2563EB] shadow-xs">
            <ShieldCheck className="h-5 w-5 text-white" aria-hidden="true" />
            <FileText
              className="absolute -right-1 -bottom-1 h-3.5 w-3.5 rounded bg-[#0F172A] p-0.5 text-blue-300"
              aria-hidden="true"
            />
          </div>
          <div className="leading-tight">
            <span className="block text-sm font-semibold tracking-tight text-white">
              InvoiceGuard AI
            </span>
            <span className="block text-[11px] font-medium text-slate-400">
              City Council Accounts
            </span>
          </div>
        </NavLink>
        <button
          type="button"
          onClick={onCloseMobile}
          className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-800 hover:text-white lg:hidden"
          aria-label="Close navigation menu"
        >
          <X className="h-5 w-5" aria-hidden="true" />
        </button>
      </div>

      {/* Navigation links */}
      <nav className="flex-1 space-y-1 overflow-y-auto px-3 py-4" aria-label="Main navigation">
        {NAV_ITEMS.map((item) => {
          const Icon = item.icon;
          const active = isItemActive(item);
          return (
            <NavLink
              key={item.label}
              to={item.to}
              onClick={onCloseMobile}
              className={`flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-medium transition-colors ${
                active
                  ? 'bg-[#2563EB] text-white shadow-xs'
                  : 'text-slate-300 hover:bg-slate-800 hover:text-white'
              }`}
              aria-current={active ? 'page' : undefined}
            >
              <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{item.label}</span>
            </NavLink>
          );
        })}
      </nav>

      {/* Footer note */}
      <div className="border-t border-slate-800 px-4 py-3">
        <p className="text-xs text-slate-400">
          Human-in-the-loop verification
        </p>
        <p className="mt-0.5 text-[11px] text-slate-500">
          Demo Mode · Local Accounts Team
        </p>
      </div>
    </div>
  );

  return (
    <>
      {/* Desktop fixed sidebar */}
      <aside className="hidden lg:fixed lg:inset-y-0 lg:left-0 lg:z-30 lg:block lg:w-56">
        {sidebarContent}
      </aside>

      {/* Mobile drawer sidebar */}
      {mobileOpen && (
        <div className="fixed inset-0 z-40 flex lg:hidden">
          <div
            className="fixed inset-0 bg-slate-900/60"
            onClick={onCloseMobile}
            aria-hidden="true"
          />
          <aside className="relative z-50 w-56 max-w-[85vw] shadow-xl">
            {sidebarContent}
          </aside>
        </div>
      )}
    </>
  );
}
