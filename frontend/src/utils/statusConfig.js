export const INVOICE_STATUS_OPTIONS = [
  { value: 'UPLOADED', label: 'Uploaded' },
  { value: 'PROCESSING', label: 'Processing' },
  { value: 'NEEDS_REVIEW', label: 'Needs Review' },
  { value: 'READY_FOR_APPROVAL', label: 'Ready for Approval' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'DUPLICATE', label: 'Duplicate' },
  { value: 'EXTRACTION_FAILED', label: 'Extraction Failed' },
];

export const STATUS_CONFIG = {
  UPLOADED: {
    label: 'Uploaded',
    badgeClass: 'bg-slate-100 text-slate-700 border-slate-200',
    dotClass: 'bg-slate-500',
  },
  PROCESSING: {
    label: 'Processing',
    badgeClass: 'bg-blue-50 text-blue-700 border-blue-200',
    dotClass: 'bg-blue-600',
  },
  NEEDS_REVIEW: {
    label: 'Needs Review',
    badgeClass: 'bg-amber-50 text-amber-800 border-amber-200',
    dotClass: 'bg-amber-500',
  },
  READY_FOR_APPROVAL: {
    label: 'Ready for Approval',
    badgeClass: 'bg-indigo-50 text-indigo-700 border-indigo-200',
    dotClass: 'bg-indigo-600',
  },
  APPROVED: {
    label: 'Approved',
    badgeClass: 'bg-emerald-50 text-emerald-800 border-emerald-200',
    dotClass: 'bg-emerald-600',
  },
  REJECTED: {
    label: 'Rejected',
    badgeClass: 'bg-red-50 text-red-800 border-red-200',
    dotClass: 'bg-red-600',
  },
  DUPLICATE: {
    label: 'Duplicate',
    badgeClass: 'bg-red-50 text-red-800 border-red-200',
    dotClass: 'bg-red-600',
  },
  EXTRACTION_FAILED: {
    label: 'Extraction Failed',
    badgeClass: 'bg-amber-50 text-amber-900 border-amber-300',
    dotClass: 'bg-amber-600',
  },
};

export function getStatusConfig(status) {
  return (
    STATUS_CONFIG[status] || {
      label: status || 'Unknown',
      badgeClass: 'bg-slate-100 text-slate-700 border-slate-200',
      dotClass: 'bg-slate-400',
    }
  );
}
