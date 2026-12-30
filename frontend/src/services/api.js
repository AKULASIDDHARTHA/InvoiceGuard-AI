import axios from 'axios';

const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL?.trim() || 'http://localhost:8080/api';

const api = axios.create({
  baseURL: API_BASE_URL,
  timeout: 30000, // standard CRUD requests fail fast; upload/retry override with EXTRACTION_TIMEOUT_MS (0)
  headers: {
    Accept: 'application/json',
  },
});

// Disable Axios timeout ONLY for invoice upload & retry extraction requests.
// Standard API requests keep the 30s timeout above.
export const EXTRACTION_TIMEOUT_MS = 0;
export const POLL_TIMEOUT_MS = 15000;

/**
 * Translates Axios errors into consistent, user-friendly error objects
 * without exposing stack traces or internal server details.
 */
export function normalizeApiError(error) {
  if (error?.response) {
    const { status, data } = error.response;
    const serverMessage =
      typeof data === 'object' && data !== null && typeof data.message === 'string'
        ? data.message
        : null;

    const lowerMessage = (serverMessage || '').toLowerCase();
    let errorCategory = 'unknown';
    if (status === 429) {
      errorCategory = lowerMessage.includes('quota') ? 'quota' : 'rate_limit';
    } else if (status === 503) {
      errorCategory = 'service_unavailable';
    } else if (status === 504) {
      errorCategory = 'timeout';
    } else if (
      lowerMessage.includes('api key') ||
      lowerMessage.includes('authentication failed') ||
      lowerMessage.includes('gemini.model') ||
      lowerMessage.includes('not configured')
    ) {
      errorCategory = 'auth_config';
    } else if (status === 409) {
      errorCategory = 'conflict';
    } else if (status === 400 || status === 422) {
      errorCategory = 'validation';
    } else if (status >= 500) {
      errorCategory = 'service_unavailable';
    }

    let fallback = 'An unexpected error occurred while communicating with the server.';
    if (status === 400) fallback = 'The request was invalid. Please check your input.';
    if (status === 404) fallback = 'The requested invoice or resource could not be found.';
    if (status === 409) fallback = 'Conflict detected: this invoice may have been updated or approved by another reviewer.';
    if (status === 413) fallback = 'The uploaded file exceeds the maximum allowed size of 10 MB.';
    if (status === 415) fallback = 'Unsupported file type. Upload a valid PDF, JPG, JPEG, or PNG file.';
    if (status === 422) fallback = 'Action blocked due to unresolved validation errors or warnings.';
    if (status === 429) fallback = 'The extraction service rate limit or quota was reached. Please retry later or enter details manually.';
    if (status === 503) fallback = 'The AI extraction service is temporarily unavailable due to high demand. Please retry later or enter details manually.';
    if (status >= 500) fallback = 'The backend service encountered an error. Please try again later.';

    return {
      status,
      errorCategory,
      isNetworkError: false,
      isTimeout: status === 504,
      isConflict: status === 409,
      isValidationError: status === 400 || status === 422,
      message: serverMessage || fallback,
    };
  }

  if (error?.code === 'ECONNABORTED' || error?.code === 'ETIMEDOUT') {
    return {
      status: 0,
      errorCategory: 'frontend_timeout',
      isNetworkError: true,
      isTimeout: true,
      isFrontendTimeout: true,
      isConflict: false,
      isValidationError: false,
      message:
        'The browser request timed out before receiving a response. The backend may still be processing or may have finished extracting — checking latest status before retrying.',
    };
  }

  return {
    status: 0,
    errorCategory: 'network',
    isNetworkError: true,
    isTimeout: false,
    isFrontendTimeout: false,
    isConflict: false,
    isValidationError: false,
    message:
      'Unable to connect to the InvoiceGuard backend. Ensure the Spring Boot server is running.',
  };
}

api.interceptors.response.use(
  (response) => response,
  (error) => Promise.reject(normalizeApiError(error))
);

export { API_BASE_URL };
export default api;
