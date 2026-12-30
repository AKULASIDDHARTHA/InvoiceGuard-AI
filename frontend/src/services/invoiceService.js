import api, { API_BASE_URL, EXTRACTION_TIMEOUT_MS, POLL_TIMEOUT_MS } from './api';

export async function getInvoiceStatistics() {
  const { data } = await api.get('/invoices/statistics');
  return data;
}

export async function getInvoices({ page = 0, size = 10, status = '', search = '', sort = 'createdAt,desc' } = {}) {
  const params = { page, size, sort };
  if (status) params.status = status;
  if (search && search.trim()) params.search = search.trim();
  const { data } = await api.get('/invoices', { params });
  return data;
}

export async function getInvoiceById(id, { timeout } = {}) {
  const { data } = await api.get(`/invoices/${id}`, timeout ? { timeout } : undefined);
  return data;
}

export async function uploadInvoice(file, { onUploadProgress } = {}) {
  const formData = new FormData();
  formData.append('file', file);
  // Let Axios/browser set Content-Type with the proper multipart boundary automatically.
  // Disable client timeout so long-running upload/async submission is never aborted prematurely.
  const { data } = await api.post('/invoices/upload', formData, {
    timeout: EXTRACTION_TIMEOUT_MS,
    onUploadProgress,
  });
  return data;
}

export async function retryExtraction(id) {
  const { data } = await api.post(`/invoices/${id}/retry-extraction`, null, {
    timeout: EXTRACTION_TIMEOUT_MS,
  });
  return data;
}

export async function pollInvoiceById(id) {
  return getInvoiceById(id, { timeout: POLL_TIMEOUT_MS });
}

export function notifyInvoiceDataChanged() {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event('invoiceguard:data-changed'));
  }
}

export async function validateInvoice(id) {
  const { data } = await api.post(`/invoices/${id}/validate`);
  return data;
}

export async function getInvoiceValidation(id) {
  const { data } = await api.get(`/invoices/${id}/validation`);
  return data;
}

export async function updateInvoice(id, payload) {
  const { data } = await api.put(`/invoices/${id}`, payload);
  return data;
}

export async function acknowledgeWarning(id, issueId, payload) {
  const { data } = await api.post(`/invoices/${id}/issues/${issueId}/acknowledge`, payload);
  return data;
}

export async function approveInvoice(id, version) {
  const { data } = await api.post(`/invoices/${id}/approve`, { version });
  return data;
}

export async function rejectInvoice(id, reason, version) {
  const { data } = await api.post(`/invoices/${id}/reject`, { reason, version });
  return data;
}

export async function getAuditLogs(id) {
  const { data } = await api.get(`/invoices/${id}/audit-logs`);
  return data;
}

export function getInvoiceFileUrl(id) {
  return `${API_BASE_URL}/invoices/${id}/file`;
}

export async function fetchInvoiceFileBlob(id) {
  const response = await api.get(`/invoices/${id}/file`, {
    responseType: 'blob',
    headers: { Accept: 'application/pdf,image/jpeg,image/png,*/*' },
  });
  const contentType =
    response.headers?.['content-type'] || response.data?.type || 'application/octet-stream';
  return {
    blob: response.data,
    contentType: contentType.split(';')[0].trim().toLowerCase(),
  };
}
