import { useCallback, useMemo, useState } from 'react';
import { AlertTriangle, ArrowUpRight, Check, Copy, Download, KeyRound, Link2, LogOut, RefreshCw, ShieldCheck, Trash2, UserRound, WalletCards } from 'lucide-react';
import { Link, useLocation } from 'react-router-dom';
import { Button, FormError, InlineNotice, PageHeader, Panel, Skeleton, StatePanel, StatusBadge } from '../components/ui';
import { useAuth } from '../auth/AuthContext';
import { useProject } from '../components/ProjectContext';
import { api } from '../lib/api';
import type { AccountClosure } from '../types/api';
import { formatDate, networkName } from '../lib/format';
import { useApiData } from '../lib/useApiData';

export function ProfilePage() {
  const loader = useCallback((signal: AbortSignal) => api.getIdentity(signal), []);
  const { data, loading, error, reload } = useApiData(loader);
  const location = useLocation();
  // Planting totals live on the project register (GET /api/v1/projects), which
  // ProjectProvider already fetches; the identity response carries no counts.
  const { projectId, rows } = useProject();
  const impactRow = useMemo(() => {
    if (projectId) return rows.find((row) => row.id === projectId);
    // With no project chosen, a single authorized project is unambiguous;
    // several is not, so nothing is asserted until one is selected.
    return rows.length === 1 ? rows[0] : undefined;
  }, [rows, projectId]);
  const [retrying, setRetrying] = useState(false);

  const [actionError, setActionError] = useState('');
  const [copied, setCopied] = useState(false);

  const { logout } = useAuth();
  const [exporting, setExporting] = useState(false);
  const [showClose, setShowClose] = useState(false);
  const [closePassword, setClosePassword] = useState('');
  const [closing, setClosing] = useState(false);
  const [closure, setClosure] = useState<AccountClosure | null>(null);

  const downloadMyData = async () => {
    setExporting(true);
    setActionError('');
    try {
      const blob = await api.downloadMyData();
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = 'baharimrv-my-data.json';
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'The data export download failed.');
    } finally {
      setExporting(false);
    }
  };

  const closeAccount = async () => {
    setClosing(true);
    setActionError('');
    try {
      setClosure(await api.closeMyAccount(closePassword));
      setShowClose(false);
      setClosePassword('');
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'Account closure failed.');
    } finally {
      setClosing(false);
    }
  };

  const retry = async () => {
    setRetrying(true);
    setActionError('');
    try { await api.retryIdentity(); reload(); }
    catch (cause) { setActionError(cause instanceof Error ? cause.message : 'Identity provisioning retry failed.'); }
    finally { setRetrying(false); }
  };

  const copyDid = async () => {
    if (!data?.did) return;
    await navigator.clipboard.writeText(data.did);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1800);
  };

  return (
    <>
      <PageHeader title="Identity & linked platforms" description={data ? `Your ${networkName(data.network)} identity, role capabilities, and explicit federation links.` : 'Your ledger identity, role capabilities, and explicit federation links.'} meta={data ? <StatusBadge status={data.status} /> : undefined} actions={<Button variant="secondary" icon={RefreshCw} onClick={reload} loading={loading}>Refresh identity</Button>} />
      {location.state?.linked && <InlineNotice tone="success" title="Jahazi link completed">The backend accepted the issuer/subject link. Current status below comes from a fresh identity response.</InlineNotice>}
      {loading && <div className="profile-layout"><Panel><Skeleton rows={6} /></Panel><Panel><Skeleton rows={5} /></Panel></div>}
      {!loading && error && <StatePanel kind="error" title="Identity profile unavailable" onRetry={reload}><p>{error}</p></StatePanel>}
      {!loading && data && <>
        {data.status === 'identity_pending' && <InlineNotice tone="warning" title="Identity provisioning pending">Your account is not fully active until the wallet, resolvable DID document, and required role capability succeed. Provisioning retries are idempotent.</InlineNotice>}
        {data.status === 'identity_failed' && <InlineNotice tone="danger" title="Identity provisioning failed">{data.provisioningError ?? 'The backend reported a provisioning failure. Retry safely; no duplicate identity should be created.'}</InlineNotice>}
        <FormError message={actionError} />
        <div className="profile-layout">
          <div className="profile-main">
            <section className="identity-card">
              <div className="identity-card-head"><div className="identity-avatar"><UserRound size={25} /></div><div><span>Local BahariMRV account</span><h2>{data.user.name}</h2><p>{data.user.email} · {data.user.role}</p></div><StatusBadge status={data.status} /></div>
              <div className="identity-network"><ShieldCheck size={18} /><span>{networkName(data.network)}</span><strong>{data.network === 'sandbox' ? 'Sandbox identity · not a public network' : 'Ledger identity'}</strong></div>
              <dl className="identity-data"><div><dt>DID identifier</dt><dd>{data.did ? <><span className="mono hash-value">{data.did}</span><button className="icon-button" onClick={copyDid} aria-label="Copy DID">{copied ? <Check size={16} /> : <Copy size={16} />}</button></> : 'Not provisioned'}</dd></div><div><dt>Ledger address</dt><dd className="mono hash-value">{data.address ?? 'Not provisioned'}</dd></div><div><dt>DID document reference</dt><dd className="mono hash-value">{data.didDocumentReference ?? 'Not provisioned'}</dd></div><div><dt>Managed key custody</dt><dd><span className="key-reference"><KeyRound size={15} />{data.keyCustodyReference ?? 'No key reference returned'}</span><small>Key material and recovery secrets are never included.</small></dd></div></dl>
              {data.status !== 'active' && <Button icon={RefreshCw} loading={retrying} onClick={retry}>Retry identity provisioning</Button>}
            </section>
            <Panel title="Role capabilities" description="Local roles authorize product access; chain capabilities are listed separately by the backend.">
              {data.roleCapabilities.length ? <div className="capability-list">{data.roleCapabilities.map((capability) => <div key={`${capability.role}-${capability.reference}`}><span className="capability-icon"><ShieldCheck size={17} /></span><div><strong>{capability.role}</strong><span className="mono">{capability.reference ?? 'No chain reference'}</span></div><StatusBadge status={capability.status} /></div>)}</div> : <StatePanel kind="empty" title="No active role capabilities"><p>Role approval and identity provisioning must complete before protected conservation operations are available.</p></StatePanel>}
            </Panel>
            <Panel title="Planting impact" description="Seedlings planted and surviving counts come from field-visit monitoring records for the selected project, never claims." className="mw-card">
              {impactRow ? <>
                <div className="mw-grid2">
                  <div><strong className="mw-big green">{impactRow.seedlingsPlanted.toLocaleString()}</strong><span className="xs mut">seedlings planted</span></div>
                  <div><strong className="mw-big green">{impactRow.seedlingsSurvived.toLocaleString()}</strong><span className="xs mut">surviving (latest MRV)</span></div>
                </div>
                <div className="mw-inp"><span className="mut">Survival rate</span><span className="mw-big">{impactRow.survivalRate !== '' ? `${impactRow.survivalRate}%` : 'Not yet calculable'}</span><span className="xs mut">{impactRow.name}{impactRow.latestMrvAt ? ` · last record ${formatDate(impactRow.latestMrvAt)}` : ' · no monitoring record dated yet'}</span></div>
                <div className="mw-row" style={{gap:8,marginTop:8}}>
                  <StatusBadge status={impactRow.verificationState} />
                  <span className="mw-chip">{impactRow.proofAvailable ? 'Proof document available' : 'No proof document yet'}</span>
                </div>
                <p className="optional">Manual field visits (GPS, survival count, photos, voice) feed these figures. A manager-attested completion remains unverified until an independent verifier approves it.</p>
              </> : <StatePanel kind="empty" title="No project selected"><p>Planting totals are read per project from the register at <Link className="text-link" to="/app/projects">Projects</Link>. Nothing is shown here until the API returns counts for the selected project.</p></StatePanel>}
            </Panel>
          </div>
          <aside className="profile-side">
            <Panel title="Linked platforms" description="Identity is keyed by issuer and subject, never contact-field matching." action={<Link className="button button-secondary button-small" to="/auth/link"><Link2 size={15} />Link account</Link>}>
              {data.linkedPlatforms.length ? <div className="linked-platforms">{data.linkedPlatforms.map((platform) => <article key={`${platform.issuer}-${platform.subject}`}><div className="platform-heading"><span className="platform-mark">J</span><div><strong>{platform.platform}</strong><span>Linked {formatDate(platform.linkedAt)}</span></div><StatusBadge status={platform.status} /></div><dl><div><dt>Issuer</dt><dd className="mono hash-value">{platform.issuer}</dd></div><div><dt>Subject</dt><dd className="mono hash-value">{platform.subject}</dd></div></dl><p>Local BahariMRV roles remain authoritative. Unlinking and grant revocation are backend-controlled.</p></article>)}</div> : <StatePanel kind="empty" title="No linked platforms"><p>Use explicit account linking to connect this authenticated account with a Jahazi issuer and subject.</p><Link className="text-link" to="/auth/link">Link Jahazi <ArrowUpRight size={14} /></Link></StatePanel>}
            </Panel>
            <Panel title="Wallet & security" description="Managed custody without plaintext key fallback."><div className="security-list"><div><WalletCards size={17} /><span>Managed wallet</span><StatusBadge status={data.address ? 'active' : data.status} /></div><div><KeyRound size={17} /><span>KMS-backed key reference</span><StatusBadge status={data.keyCustodyReference ? 'active' : 'pending'} /></div><div><ShieldCheck size={17} /><span>Chain network</span><strong>{networkName(data.network)}</strong></div></div></Panel>
            {data.transactionReferences.length > 0 && <Panel title="Provisioning transactions"><ul className="transaction-reference-list">{data.transactionReferences.map((reference) => <li key={reference} className="mono">{reference}</li>)}</ul></Panel>}
            <Panel title="Data & access" description="A copy of what the platform holds about you, and the way out of it.">
              {closure ? <div style={{ display: 'grid', gap: 10 }}>
                <InlineNotice tone="warning" title="Account closed">
                  <p>The account was closed at {formatDate(closure.closedAt)}. Nothing here can undo it, because the identity fields it would restore are already gone.</p>
                </InlineNotice>
                <p className="field-help"><strong>Identity fields replaced:</strong> {countList(closure.anonymised)}</p>
                <p className="field-help"><strong>Credentials ended:</strong> {countList(closure.revoked)}</p>
                <p className="field-help"><strong>Rows kept so anchored claims still resolve:</strong> {countList(closure.preserved)}</p>
                <ul style={{ margin: 0, paddingLeft: 18 }}>{closure.consequences.map((consequence) => <li key={consequence} className="field-help">{consequence}</li>)}</ul>
                <Button icon={LogOut} onClick={() => void logout()}>Return to sign-in</Button>
              </div> : <div style={{ display: 'grid', gap: 12 }}>
                <p className="field-help">Download first: once the account is closed you cannot authenticate again, and the export endpoint needs a live session.</p>
                <div><Button variant="secondary" icon={Download} loading={exporting} onClick={downloadMyData}>Download my data</Button></div>
                {!showClose
                  ? <div><Button variant="danger" icon={Trash2} onClick={() => setShowClose(true)}>Close this account</Button></div>
                  : <div style={{ display: 'grid', gap: 10 }}>
                    <div className="field" style={{ marginBottom: 0 }}>
                      <label htmlFor="close-account-password">Confirm your password</label>
                      <input id="close-account-password" type="password" autoComplete="current-password" value={closePassword} onChange={(event) => setClosePassword(event.target.value)} />
                      <p className="field-help">Closure is final: your sessions and grants are destroyed, your managed key references are revoked so no new on-chain signature can be attributed to your DID, and your email address is released. Conservation records that an anchor points at are preserved without your name.</p>
                    </div>
                    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                      <Button variant="danger" icon={AlertTriangle} loading={closing} disabled={!closePassword} onClick={closeAccount}>Close account permanently</Button>
                      <Button variant="quiet" onClick={() => { setShowClose(false); setClosePassword(''); }}>Keep my account</Button>
                    </div>
                  </div>}
              </div>}
            </Panel>
          </aside>
        </div>
      </>}
    </>
  );
}

// Only non-zero counts are named: "0 key_references" reads as an action that was
// taken, and silence about what was destroyed is its own kind of claim.
function countList(values: Record<string, number>): string {
  const entries = Object.entries(values).filter(([, count]) => count > 0);
  return entries.length ? entries.map(([table, count]) => `${count} ${table}`).join(', ') : 'none';
}
