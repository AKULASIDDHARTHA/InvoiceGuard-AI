import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  Copy,
  FileText,
  RefreshCw,
  Upload,
} from 'lucide-react';
import { toast } from 'sonner';
import { StatCard } from '../components/common/StatCard';
import { LoadingSpinner } from '../components/common/LoadingSpinner';
import { EmptyState } from '../components/common/EmptyState';
import { ErrorState } from '../components/common/ErrorState';
import { InvoiceTable } from '../components/invoice/InvoiceTable';
import { getInvoices, getInvoiceStatistics } from '../services/invoiceService';

export function DashboardPage() {
  const navigate = useNavigate();
  const [stats, setStats] = useState(null);
  const [recentInvoices, setRecentInvoices] = useState([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState(null);

  const loadDashboard = useCallback(async ({ isRefresh = false } = {}) => {
    if (isRefresh) {
      setRefreshing(true);
    } else {
      setLoading(true);
    }
    setError(null);

    try {
      const [statsData, recentPage] = await Promise.all([
        getInvoiceStatistics(),
        getInvoices({ page: 0, size: 6, sort: 'createdAt,desc' }),
      ]);
      setStats(statsData);
      setRecentInvoices(Array.isArray(recentPage?.content) ? recentPage.content : []);
      if (isRefresh) {
        toast.success('Dashboard updated.');
      }
    } catch (err) {
      setError(err?.message || 'Unable to load dashboard data from the backend.');
      if (isRefresh) {
        toast.error(err?.message || 'Failed to refresh dashboard.');
      }
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, []);

  useEffect(() => {
    loadDashboard();
    const handleDataChanged = () => loadDashboard();
    window.addEventListener('invoiceguard:data-changed', handleDataChanged);
    return () => {
      window.removeEventListener('invoiceguard:data-changed', handleDataChanged);
    };
  }, [loadDashboard]);

  return (
    <div className="space-y-5">
      {/* Action bar (heading lives in the shared top Header to avoid duplication) */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm text-slate-600">
          Live invoice processing counts and recent council submissions.
        </p>

        <div className="flex items-center gap-2.5 shrink-0">
          <button
            type="button"
            onClick={() => loadDashboard({ isRefresh: true })}
            disabled={loading || refreshing}
            className="inline-flex items-center gap-2 rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-sm font-medium text-slate-700 shadow-xs transition-colors hover:bg-slate-50 disabled:opacity-60"
          >
            <RefreshCw
              className={`h-4 w-4 ${refreshing ? 'animate-spin' : ''}`}
              aria-hidden="true"
            />
            Refresh
          </button>
          <Link
            to="/upload"
            className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-4 py-2 text-sm font-medium text-white shadow-xs transition-colors hover:bg-blue-700"
          >
            <Upload className="h-4 w-4" aria-hidden="true" />
            Upload Invoice
          </Link>
        </div>
      </div>

      {loading ? (
        <div className="rounded-xl border border-slate-200 bg-white">
          <LoadingSpinner label="Loading invoice statistics..." fullPage />
        </div>
      ) : error ? (
        <ErrorState
          title="Could not load dashboard"
          message={error}
          onRetry={() => loadDashboard()}
        />
      ) : (
        <>
          {/* Database-backed statistics cards: 1 col mobile, 2 cols tablet, 4 cols desktop */}
          <section
            aria-label="Invoice summary metrics"
            className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4"
          >
            <StatCard
              title="Total Invoices"
              value={stats?.totalInvoices ?? 0}
              subtitle="All recorded submissions"
              icon={FileText}
              tone="blue"
              onClick={() => navigate('/invoices')}
            />
            <StatCard
              title="Needs Review"
              value={stats?.needsReview ?? 0}
              subtitle={
                stats?.readyForApproval
                  ? `${stats.readyForApproval} ready for approval`
                  : 'Awaiting clerk verification'
              }
              icon={AlertTriangle}
              tone="amber"
              onClick={() => navigate('/invoices?status=NEEDS_REVIEW')}
            />
            <StatCard
              title="Approved Invoices"
              value={stats?.approved ?? 0}
              subtitle="Verified by accounts team"
              icon={CheckCircle2}
              tone="green"
              onClick={() => navigate('/invoices?status=APPROVED')}
            />
            <StatCard
              title="Duplicate Invoices"
              value={stats?.duplicates ?? 0}
              subtitle="Flagged for duplicate review"
              icon={Copy}
              tone="red"
              onClick={() => navigate('/invoices?status=DUPLICATE')}
            />
          </section>

          {/* Recent invoices section */}
          <section aria-label="Recent invoices" className="space-y-3">
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold text-slate-900">Recent Invoices</h3>
              <Link
                to="/invoices"
                className="inline-flex items-center gap-1 text-sm font-medium text-[#2563EB] hover:text-blue-700"
              >
                View all
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </Link>
            </div>

            {recentInvoices.length === 0 ? (
              <EmptyState
                title="No invoices uploaded yet"
                description="Upload your first PDF, JPG, or PNG invoice to start AI extraction and deterministic validation."
                action={
                  <Link
                    to="/upload"
                    className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-4 py-2 text-sm font-medium text-white hover:bg-blue-700"
                  >
                    <Upload className="h-4 w-4" aria-hidden="true" />
                    Upload Invoice
                  </Link>
                }
              />
            ) : (
              <InvoiceTable invoices={recentInvoices} />
            )}
          </section>
        </>
      )}
    </div>
  );
}
