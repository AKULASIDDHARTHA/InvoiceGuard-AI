import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ChevronLeft, ChevronRight, RefreshCw, Search, Upload, X } from 'lucide-react';
import { toast } from 'sonner';
import { InvoiceTable } from '../components/invoice/InvoiceTable';
import { LoadingSpinner } from '../components/common/LoadingSpinner';
import { EmptyState } from '../components/common/EmptyState';
import { ErrorState } from '../components/common/ErrorState';
import { getInvoices } from '../services/invoiceService';
import { useDebouncedValue } from '../hooks/useDebouncedValue';
import { INVOICE_STATUS_OPTIONS } from '../utils/statusConfig';

const PAGE_SIZE = 10;

export function InvoicesPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const statusFilter = searchParams.get('status') || '';
  const initialSearch = searchParams.get('search') || '';
  const currentPage = Math.max(0, Number.parseInt(searchParams.get('page') || '0', 10) || 0);

  const [searchInput, setSearchInput] = useState(initialSearch);
  const debouncedSearch = useDebouncedValue(searchInput, 300);

  const [pageData, setPageData] = useState({
    content: [],
    totalElements: 0,
    totalPages: 0,
    number: 0,
    size: PAGE_SIZE,
  });
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState(null);

  // Sync URL query params when debounced search changes
  useEffect(() => {
    const currentUrlSearch = searchParams.get('search') || '';
    if (debouncedSearch.trim() !== currentUrlSearch) {
      const next = new URLSearchParams(searchParams);
      if (debouncedSearch.trim()) {
        next.set('search', debouncedSearch.trim());
      } else {
        next.delete('search');
      }
      next.set('page', '0');
      setSearchParams(next, { replace: true });
    }
  }, [debouncedSearch, searchParams, setSearchParams]);

  const loadInvoices = useCallback(
    async ({ isRefresh = false } = {}) => {
      if (isRefresh) {
        setRefreshing(true);
      } else {
        setLoading(true);
      }
      setError(null);

      try {
        const querySearch = searchParams.get('search') || '';
        const data = await getInvoices({
          page: currentPage,
          size: PAGE_SIZE,
          status: statusFilter,
          search: querySearch,
          sort: 'createdAt,desc',
        });
        setPageData({
          content: Array.isArray(data?.content) ? data.content : [],
          totalElements: data?.totalElements ?? 0,
          totalPages: data?.totalPages ?? 0,
          number: data?.number ?? currentPage,
          size: data?.size ?? PAGE_SIZE,
        });
        if (isRefresh) {
          toast.success('Invoice list refreshed.');
        }
      } catch (err) {
        setError(err?.message || 'Unable to load invoices.');
        if (isRefresh) {
          toast.error(err?.message || 'Failed to refresh invoice list.');
        }
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [currentPage, statusFilter, searchParams]
  );

  useEffect(() => {
    loadInvoices();
  }, [loadInvoices]);

  function updateStatus(nextStatus) {
    const next = new URLSearchParams(searchParams);
    if (nextStatus) {
      next.set('status', nextStatus);
    } else {
      next.delete('status');
    }
    next.set('page', '0');
    setSearchParams(next);
  }

  function goToPage(targetPage) {
    const next = new URLSearchParams(searchParams);
    next.set('page', String(targetPage));
    setSearchParams(next);
  }

  function clearFilters() {
    setSearchInput('');
    setSearchParams(new URLSearchParams());
  }

  const hasFilters = Boolean(statusFilter || (searchParams.get('search') || ''));
  const startIndex = pageData.totalElements === 0 ? 0 : pageData.number * pageData.size + 1;
  const endIndex = Math.min(pageData.totalElements, (pageData.number + 1) * pageData.size);

  return (
    <div className="space-y-6">
      {/* Header row */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-slate-900">
            All Invoices
          </h2>
          <p className="mt-1 text-sm text-slate-600">
            Browse, search, and filter invoices using live backend pagination.
          </p>
        </div>

        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={() => loadInvoices({ isRefresh: true })}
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

      {/* Filter bar */}
      <div className="flex flex-col gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs sm:flex-row sm:items-center">
        <div className="relative flex-1">
          <Search
            className="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-slate-400"
            aria-hidden="true"
          />
          <input
            type="search"
            value={searchInput}
            onChange={(event) => setSearchInput(event.target.value)}
            placeholder="Search by vendor name or invoice number..."
            aria-label="Search invoices by vendor name or invoice number"
            className="w-full rounded-lg border border-slate-300 bg-white py-2 pr-3 pl-9 text-sm text-slate-900 placeholder:text-slate-400 focus:border-[#2563EB]"
          />
        </div>

        <div className="flex items-center gap-2.5">
          <select
            value={statusFilter}
            onChange={(event) => updateStatus(event.target.value)}
            aria-label="Filter invoices by status"
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 focus:border-[#2563EB]"
          >
            <option value="">All Statuses</option>
            {INVOICE_STATUS_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>

          {hasFilters && (
            <button
              type="button"
              onClick={clearFilters}
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-100"
            >
              <X className="h-4 w-4" aria-hidden="true" />
              Clear
            </button>
          )}
        </div>
      </div>

      {/* Results area */}
      {loading ? (
        <div className="rounded-xl border border-slate-200 bg-white">
          <LoadingSpinner label="Loading invoices..." fullPage />
        </div>
      ) : error ? (
        <ErrorState
          title="Could not load invoices"
          message={error}
          onRetry={() => loadInvoices()}
        />
      ) : pageData.content.length === 0 ? (
        <EmptyState
          title={hasFilters ? 'No matching invoices' : 'No invoices uploaded yet'}
          description={
            hasFilters
              ? 'No invoices match your current search or status filter. Try clearing the filters.'
              : 'Submit your first PDF or image invoice to begin automated extraction and review.'
          }
          action={
            hasFilters ? (
              <button
                type="button"
                onClick={clearFilters}
                className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
              >
                Clear filters
              </button>
            ) : (
              <Link
                to="/upload"
                className="inline-flex items-center gap-2 rounded-lg bg-[#2563EB] px-4 py-2 text-sm font-medium text-white hover:bg-blue-700"
              >
                <Upload className="h-4 w-4" aria-hidden="true" />
                Upload Invoice
              </Link>
            )
          }
        />
      ) : (
        <div className="space-y-4">
          <InvoiceTable invoices={pageData.content} />

          {/* Pagination bar */}
          <div className="flex flex-col items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white px-4 py-3 text-sm text-slate-600 shadow-xs sm:flex-row">
            <p>
              Showing <span className="font-medium text-slate-900">{startIndex}</span>–
              <span className="font-medium text-slate-900">{endIndex}</span> of{' '}
              <span className="font-medium text-slate-900">{pageData.totalElements}</span>{' '}
              invoice{pageData.totalElements === 1 ? '' : 's'}
            </p>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => goToPage(pageData.number - 1)}
                disabled={pageData.number <= 0}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 bg-white px-3 py-1.5 font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
              >
                <ChevronLeft className="h-4 w-4" aria-hidden="true" />
                Previous
              </button>
              <span className="px-2 text-xs font-medium text-slate-600">
                Page {pageData.number + 1} of {Math.max(1, pageData.totalPages)}
              </span>
              <button
                type="button"
                onClick={() => goToPage(pageData.number + 1)}
                disabled={pageData.number + 1 >= pageData.totalPages}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 bg-white px-3 py-1.5 font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
              >
                Next
                <ChevronRight className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
