import type { Overview, User, IdentityProvision, Project, Activity, VerificationRequest, AnchorAttempt, ProofDocument, AuditEvent, HealthReport } from '../types/api';

// Exported because the login call in auth/AuthContext.tsx has to reach the same
// origin as every other request. A relative literal there would hit this
// console's own host, which serves static files and no /api routes.
export const API_ROOT = (import.meta.env.VITE_API_URL ?? '').replace(/\/$/, '') + '/api/v1';

function token() { return localStorage.getItem('admin_token'); }

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  constructor(message: string, status: number, code: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

// The backend answers every failure with {"error":{"code","message"}}, and the message is
// written for the operator ("a written resolution is required", "This claim has already been
// revoked."). Throwing only the status code turns a 422 the admin could act on into a number.
async function failure(res: Response): Promise<ApiError> {
  const fallback = `Request failed: ${res.status}`;
  let body: any;
  try {
    body = await res.json();
  } catch {
    return new ApiError(fallback, res.status, '');
  }
  const detail = body?.error ?? body;
  const message = typeof detail?.message === 'string' && detail.message.trim() ? detail.message : fallback;
  const code = typeof detail?.code === 'string' ? detail.code : '';
  return new ApiError(message, res.status, code);
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json', ...(init?.headers as any) };
  const t = token();
  if (t) headers.Authorization = `Bearer ${t}`;
  if (init?.body && !headers['Content-Type']) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${API_ROOT}${path}`, { ...init, headers });
  if (!res.ok) throw await failure(res);
  return res.json() as Promise<T>;
}

export const api = {
  getHealth: () => request<HealthReport>('/health'),
  getOverview: () => request<Overview>('/admin/overview'),
  getUsers: () => request<{ items: User[] }>('/admin/users'),
  getIdentities: () => request<{ items: IdentityProvision[] }>('/admin/identities'),
  getProjects: () => request<{ items: Project[] }>('/admin/projects'),
  getActivities: () => request<{ items: Activity[] }>('/admin/activities'),
  getVerificationRequests: () => request<{ items: VerificationRequest[] }>('/admin/verification-requests'),
  getAnchors: () => request<{ items: AnchorAttempt[] }>('/admin/anchors'),
  getProofs: () => request<{ items: ProofDocument[] }>('/admin/proofs'),
  getAuditEvents: () => request<{ items: AuditEvent[] }>('/admin/audit-events'),
  getDisputes: () => request<{ items: any[] }>('/admin/disputes'),
  getCorrections: () => request<{ items: any[] }>('/admin/corrections'),
  getProvenanceEvents: () => request<{ items: any[] }>('/admin/provenance-events'),
  getCreditBatches: () => request<{ items: any[] }>('/admin/credit-batches'),
  reconcileCreditBatch: (id: string, input: { password: string; registryIssuanceId?: string; serialStart?: string; serialEnd?: string }) =>
    request<any>(`/admin/credit-batches/${encodeURIComponent(id)}/reconcile`, { method: 'POST', body: JSON.stringify(input) }),
  getListings: () => request<{ items: any[] }>('/admin/marketplace/listings'),
  updateListing: (id: string, input: { password: string; status?: string; pricePerTonne?: string; currency?: string; productType?: string }) =>
    request<any>(`/admin/marketplace/listings/${encodeURIComponent(id)}`, { method: 'PATCH', body: JSON.stringify(input) }),
  getPurchases: () => request<{ items: any[] }>('/admin/marketplace/purchases'),
  getRetirements: () => request<{ items: any[] }>('/admin/retirements'),
  getReconciliationCases: () => request<{ items: any[] }>('/admin/reconciliation-cases'),
  resolveReconciliationCase: (id: string, status: 'open' | 'resolved', password: string) =>
    request<any>(`/admin/reconciliation-cases/${encodeURIComponent(id)}`, { method: 'PATCH', body: JSON.stringify({ status, password }) }),
  getForwardOrders: () => request<{ items: any[] }>('/admin/forward-orders'),
  fulfillForwardOrder: (id: string) =>
    request<any>(`/marketplace/forward-orders/${encodeURIComponent(id)}/fulfill`, { method: 'POST', body: '{}' }),
  downloadBatchCertificate: async (batchId: string): Promise<Blob> => {
    const headers: Record<string, string> = {};
    const t = token();
    if (t) headers.Authorization = `Bearer ${t}`;
    const res = await fetch(`${API_ROOT}/credit-batches/${encodeURIComponent(batchId)}/certificate`, { headers });
    if (!res.ok) throw new Error(`Certificate download failed: ${res.status}`);
    return res.blob();
  },
  getFinancialImports: () => request<{ items: any[] }>('/admin/finance/imports'),
  getSatellitePasses: () => request<{ items: any[] }>('/admin/satellite/passes'),
  getSyncActions: () => request<{ items: any[] }>('/admin/sync-actions'),
  getMethodologies: () => request<{ items: any[] }>('/admin/methodologies'),
  search: (q: string) => request<any>(`/admin/search?q=${encodeURIComponent(q)}`),
  disableUser: (id: string, password: string) => request<any>(`/admin/users/${id}/disable`, { method: 'POST', body: JSON.stringify({ password }) } as any),
  enableUser: (id: string, password: string) => request<any>(`/admin/users/${id}/enable`, { method: 'POST', body: JSON.stringify({ password }) } as any),
  retryAnchor: (id: string, password: string) =>
    request<{
      status: string;
      activityId: string;
      eventId: string;
      commitment: string;
      transactionReference?: string;
      explorerUrl?: string;
      attempts: number;
    }>(`/admin/anchors/${id}/retry`, { method: 'POST', body: JSON.stringify({ password }) } as any),
  getConfig: () => request<{ items: any[] }>('/admin/config'),
  patchConfig: (key: string, value: string, password: string) => request<any>(`/admin/config/${encodeURIComponent(key)}`, { method: 'PATCH', body: JSON.stringify({ value, password }) } as any),
  getAlerts: () => request<{ items: any[] }>('/admin/alerts'),
  patchAlert: (id: string, status: string, password: string) => request<any>(`/admin/alerts/${id}`, { method: 'PATCH', body: JSON.stringify({ status, password }) } as any),
  getExports: () => request<{ items: any[] }>('/admin/exports'),
  getExportKinds: () => request<{ items: string[] }>('/admin/export-kinds'),
  downloadExport: async (id: string): Promise<Blob> => {
    const headers: Record<string, string> = { Accept: 'text/csv' };
    const t = token();
    if (t) headers.Authorization = `Bearer ${t}`;
    const res = await fetch(`${API_ROOT}/admin/exports/${encodeURIComponent(id)}/download`, { headers });
    if (!res.ok) throw await failure(res);
    return res.blob();
  },
  resolveDispute: (id: string, input: { password: string; outcome: string; resolution: string }) =>
    request<any>(`/admin/disputes/${encodeURIComponent(id)}/resolve`, { method: 'POST', body: JSON.stringify(input) }),
  resolveCorrection: (id: string, input: { password: string; outcome: string; resolution: string }) =>
    request<any>(`/admin/corrections/${encodeURIComponent(id)}/resolve`, { method: 'POST', body: JSON.stringify(input) }),
  revokeAnchor: (id: string, input: { password: string; reason: string }) =>
    request<any>(`/admin/anchors/${encodeURIComponent(id)}/revoke`, { method: 'POST', body: JSON.stringify(input) }),
  // Only projectId, from and to survive into the stored job; the create route drops
  // anything else, so the console does not offer filters that would silently vanish.
  createExport: (input: { kind: string; password: string; filters?: Record<string, string> }) =>
    request<any>('/admin/exports', { method: 'POST', body: JSON.stringify(input) }),
  getEvidence: () => request<{ items: any[] }>('/admin/evidence'),
  getDataQuality: () => request<any>('/admin/data-quality'),
  getIntegrations: () => request<{ modes: Record<string, string>; serverTime: string }>('/admin/integrations'),
};
