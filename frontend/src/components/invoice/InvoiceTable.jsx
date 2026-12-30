import { Link } from 'react-router-dom';
import { Eye } from 'lucide-react';
import { StatusBadge } from '../common/StatusBadge';
import { formatCurrency, formatDate, formatDateTime } from '../../utils/formatters';

export function InvoiceTable({ invoices }) {
  return (
    <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
      <div className="overflow-x-auto">
        <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
          <thead className="bg-slate-50 text-xs font-semibold tracking-wide text-slate-600 uppercase">
            <tr>
              <th scope="col" className="px-4 py-3">Invoice Number</th>
              <th scope="col" className="px-4 py-3">Vendor Name</th>
              <th scope="col" className="px-4 py-3">Invoice Date</th>
              <th scope="col" className="px-4 py-3 text-right">Amount</th>
              <th scope="col" className="px-4 py-3">Status</th>
              <th scope="col" className="px-4 py-3">Uploaded</th>
              <th scope="col" className="px-4 py-3 text-right">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 bg-white">
            {invoices.map((invoice) => {
              const needsAction =
                invoice.status === 'NEEDS_REVIEW' ||
                invoice.status === 'READY_FOR_APPROVAL' ||
                invoice.status === 'EXTRACTION_FAILED';

              return (
                <tr
                  key={invoice.id}
                  className="transition-colors hover:bg-slate-50/80"
                >
                  <td className="px-4 py-3.5 font-medium whitespace-nowrap text-slate-900">
                    {invoice.invoiceNumber || (
                      <span className="font-normal text-slate-400">Not extracted</span>
                    )}
                  </td>
                  <td className="px-4 py-3.5 text-slate-700">
                    <div className="max-w-[220px] truncate" title={invoice.vendorName || invoice.originalFileName}>
                      {invoice.vendorName || (
                        <span className="text-slate-400">{invoice.originalFileName || '—'}</span>
                      )}
                    </div>
                  </td>
                  <td className="px-4 py-3.5 whitespace-nowrap text-slate-600">
                    {formatDate(invoice.invoiceDate)}
                  </td>
                  <td className="px-4 py-3.5 text-right font-medium whitespace-nowrap text-slate-900 tabular-nums">
                    {formatCurrency(invoice.totalAmount, invoice.currency)}
                  </td>
                  <td className="px-4 py-3.5 whitespace-nowrap">
                    <StatusBadge status={invoice.status} />
                  </td>
                  <td className="px-4 py-3.5 whitespace-nowrap text-slate-500">
                    {formatDateTime(invoice.createdAt)}
                  </td>
                  <td className="px-4 py-3.5 text-right whitespace-nowrap">
                    <Link
                      to={`/invoices/${invoice.id}`}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 transition-colors hover:border-blue-300 hover:bg-blue-50 hover:text-[#2563EB]"
                    >
                      <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                      {needsAction ? 'Review' : 'View'}
                    </Link>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}
