import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ArrowDownLeft, ArrowUpRight, Copy, Download, ExternalLink, Landmark, RefreshCw, Scale, ShieldCheck, WalletCards } from 'lucide-react';
import { ProjectGate } from '../components/ProjectGate';
import { useProject } from '../components/ProjectContext';
import { Button, EmptyTableRow, FormError, InlineNotice, PageHeader, Panel, Skeleton, StatePanel, StatusBadge } from '../components/ui';
import { ApiError, api } from '../lib/api';
import { formatAmount, formatDate, titleCase } from '../lib/format';
import { useApiData } from '../lib/useApiData';
import type { ProjectPayouts, Withdrawal } from '../types/api';

function ManagerPayouts({ projectId }: { projectId: string }) {
  const [payouts, setPayouts] = useState<ProjectPayouts | null>(null);
  const [withdrawals, setWithdrawals] = useState<Withdrawal[]>([]);
  const [forbidden, setForbidden] = useState(false);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');

  const [mpesaPhone, setMpesaPhone] = useState('');
  const [phoneSaved, setPhoneSaved] = useState(false);
  const [stripeCountry, setStripeCountry] = useState('');
  const [currency, setCurrency] = useState('KES');
  const [amount, setAmount] = useState('');
  const [withdrawPhone, setWithdrawPhone] = useState('');
  const [password, setPassword] = useState('');
  const [working, setWorking] = useState(false);
  const [actionError, setActionError] = useState('');
  const [notice, setNotice] = useState('');

  const refresh = useCallback(async (quiet = false) => {
    if (!quiet) setLoading(true);
    setLoadError('');
    try {
      const [p, w] = await Promise.all([api.getProjectPayouts(projectId), api.getProjectWithdrawals(projectId)]);
      setPayouts(p);
      setWithdrawals(w);
      setMpesaPhone(p.account.mpesaPhone ?? '');
      setWithdrawPhone((prev) => prev || (p.account.mpesaPhone ?? ''));
      setCurrency((prev) => {
        if (p.balances.some((b) => b.currency === prev)) return prev;
        return p.balances[0]?.currency ?? 'KES';
      });
      setForbidden(false);
    } catch (cause) {
      if (cause instanceof ApiError && cause.status === 403) {
        setForbidden(true);
        setPayouts(null);
      } else {
        setLoadError(cause instanceof Error ? cause.message : 'Payout balances could not be loaded.');
      }
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => { void refresh(); }, [refresh]);

  if (forbidden) return null;
  if (loading && !payouts) return <Panel title="Manager payouts"><Skeleton rows={4} label="Loading payout balances" /></Panel>;
  if (!payouts) {
    return <Panel title="Manager payouts">{loadError ? <StatePanel kind="error" title="Payout balances unavailable" onRetry={() => void refresh()}><p>{loadError}</p></StatePanel> : null}</Panel>;
  }

  const rail: 'mpesa' | 'stripe' = currency === 'KES' ? 'mpesa' : 'stripe';
  const selectedBalance = payouts.balances.find((b) => b.currency === currency);

  const savePhone = async () => {
    setWorking(true);
    setActionError('');
    setPhoneSaved(false);
    try {
      const account = await api.updatePayoutAccount(mpesaPhone);
      setPayouts({ ...payouts, account });
      setMpesaPhone(account.mpesaPhone ?? '');
      setPhoneSaved(true);
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'M-Pesa phone could not be saved.');
    } finally {
      setWorking(false);
    }
  };

  const onboardStripe = async () => {
    setWorking(true);
    setActionError('');
    try {
      const res = await api.startStripeOnboarding(stripeCountry.trim() || undefined);
      setPayouts({ ...payouts, account: res.account });
      window.open(res.url, '_blank', 'noopener,noreferrer');
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'Stripe onboarding link could not be created.');
    } finally {
      setWorking(false);
    }
  };

  const submitWithdrawal = async (event: FormEvent) => {
    event.preventDefault();
    if (!amount.trim() || !password) { setActionError('Enter an amount and confirm your password.'); return; }
    setWorking(true);
    setActionError('');
    setNotice('');
    try {
      const step = await api.stepUp(password, 'withdrawal_payout');
      const created = await api.requestWithdrawal(projectId, {
        amount: amount.trim(),
        currency,
        rail,
        phoneNumber: rail === 'mpesa' ? (withdrawPhone.trim() || undefined) : undefined,
        stepUpCode: step.stepUpCode,
        idempotencyKey: crypto.randomUUID(),
      });
      setPassword('');
      if (created.status === 'paid') {
        setNotice(`Withdrawal paid · receipt ${created.providerReceipt ?? created.providerReference ?? created.id}`);
      } else if (created.status === 'failed') {
        setActionError(created.failureReason || 'The provider rejected this payout. Reserved funds were released.');
      } else {
        setNotice(`Withdrawal ${created.status}. Funds remain held until the provider confirms payout.`);
      }
      await refresh(true);
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'Withdrawal could not be submitted.');
      setPassword('');
    } finally {
      setWorking(false);
    }
  };

  return (
    <Panel
      title="Manager payouts & withdrawals"
      description="Operating revenue share available for withdrawal via M-Pesa B2C (KES) or Stripe Connect (international currencies). Balances are calculated on the server and holds are placed atomically."
      action={<Button variant="secondary" icon={RefreshCw} onClick={() => void refresh()} loading={loading}>Refresh payouts</Button>}
    >
      <div className="table-scroll" style={{ marginBottom: 16 }}>
        <table>
          <thead><tr><th>Currency</th><th className="align-right">Earned</th><th className="align-right">Held / withdrawn</th><th className="align-right">Available</th></tr></thead>
          <tbody>
            {payouts.balances.map((b) => (
              <tr key={b.currency}>
                <td data-label="Currency"><strong>{b.currency}</strong></td>
                <td data-label="Earned" className="align-right">{formatAmount(b.earned)}</td>
                <td data-label="Held / withdrawn" className="align-right">{formatAmount(b.heldOrWithdrawn)}</td>
                <td data-label="Available" className="align-right"><strong>{formatAmount(b.available)}</strong></td>
              </tr>
            ))}
            {!payouts.balances.length && <EmptyTableRow colSpan={4}>No project operating revenue has been allocated yet.</EmptyTableRow>}
          </tbody>
        </table>
      </div>

      {notice && <InlineNotice tone="success" title="Payout update">{notice}</InlineNotice>}
      <FormError message={actionError} />
      {loadError && <FormError message={loadError} />}

      <div className="wallet-detail-grid" style={{ marginTop: 16 }}>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <h3>Payout destinations</h3>
          <div className="field">
            <label htmlFor="payout-mpesa-phone">M-Pesa payout phone</label>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              <input id="payout-mpesa-phone" className="mw-inp" value={mpesaPhone} onChange={(e) => { setMpesaPhone(e.target.value); setPhoneSaved(false); }} placeholder="0712 345 678 or 254712345678" />
              <Button variant="secondary" onClick={() => void savePhone()} disabled={working}>Save phone</Button>
            </div>
            {phoneSaved && <p className="field-help">Saved M-Pesa destination: {payouts.account.mpesaPhone}</p>}
          </div>
          <div className="field">
            <label htmlFor="stripe-connect-country">Stripe Connect (international)</label>
            <p className="field-help">
              {payouts.account.stripeAccountId
                ? `Account ${payouts.account.stripeAccountId} · ${payouts.account.stripePayoutsEnabled ? 'payouts enabled' : 'onboarding not complete'}`
                : 'No Stripe Connect account linked yet.'}
            </p>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
              <input id="stripe-connect-country" className="mw-inp" style={{ maxWidth: 160 }} maxLength={2} value={stripeCountry} onChange={(e) => setStripeCountry(e.target.value.toUpperCase())} placeholder="US" aria-label="Stripe account country (2-letter ISO)" />
              <Button variant="secondary" icon={ExternalLink} onClick={() => void onboardStripe()} disabled={working}>
                {payouts.account.stripeAccountId ? 'Continue Stripe onboarding' : 'Set up Stripe Connect'}
              </Button>
              <Button variant="secondary" onClick={() => void refresh()} disabled={working}>Check status</Button>
            </div>
          </div>
        </div>

        <form onSubmit={submitWithdrawal} className="purchase-form" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <h3 style={{ margin: 0 }}>Request withdrawal</h3>
          <div className="field">
            <label htmlFor="withdraw-currency">Currency &amp; rail</label>
            <select id="withdraw-currency" className="mw-inp" value={currency} onChange={(e) => setCurrency(e.target.value)}>
              {(payouts.balances.length ? payouts.balances.map((b) => b.currency) : ['KES', 'USD']).map((code) => (
                <option key={code} value={code}>{code === 'KES' ? 'KES · M-Pesa B2C' : `${code} · Stripe Connect`}</option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="withdraw-amount">Amount ({currency})</label>
            <input id="withdraw-amount" className="mw-inp" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} placeholder={selectedBalance ? formatAmount(selectedBalance.available) : '0.00'} required />
            {rail === 'mpesa' && <p className="field-help">M-Pesa payouts require a whole KES amount.</p>}
          </div>
          {rail === 'mpesa' && (
            <div className="field">
              <label htmlFor="withdraw-phone">Destination M-Pesa phone (optional if saved above)</label>
              <input id="withdraw-phone" className="mw-inp" value={withdrawPhone} onChange={(e) => setWithdrawPhone(e.target.value)} placeholder="254712345678" />
            </div>
          )}
          {rail === 'stripe' && !payouts.account.stripePayoutsEnabled && (
            <InlineNotice tone="warning" title="Stripe onboarding required">Complete Stripe Connect onboarding and enable payouts before withdrawing international funds.</InlineNotice>
          )}
          <div className="field">
            <label htmlFor="withdraw-password">Confirm password</label>
            <input id="withdraw-password" type="password" autoComplete="current-password" className="mw-inp" value={password} onChange={(e) => setPassword(e.target.value)} required />
          </div>
          <Button type="submit" loading={working} disabled={working || !amount.trim() || !password}>Withdraw funds</Button>
        </form>
      </div>

      <div className="table-scroll" style={{ marginTop: 16 }}>
        <table>
          <thead><tr><th>Amount</th><th>Rail</th><th>Status</th><th>Receipt / reference</th><th>Requested</th></tr></thead>
          <tbody>
            {withdrawals.map((w) => (
              <tr key={w.id}>
                <td data-label="Amount"><strong>{w.amount} {w.currency}</strong></td>
                <td data-label="Rail">{w.rail === 'mpesa' ? 'M-Pesa B2C' : 'Stripe Connect'}</td>
                <td data-label="Status"><StatusBadge status={w.status} />{w.failureReason && <div className="xs mut" style={{ marginTop: 4 }}>{w.failureReason}</div>}</td>
                <td data-label="Receipt" className="mono">{w.providerReceipt ?? w.providerReference ?? '—'}</td>
                <td data-label="Requested">{formatDate(w.createdAt)}</td>
              </tr>
            ))}
            {!withdrawals.length && <EmptyTableRow colSpan={5}>No withdrawals requested for this project yet.</EmptyTableRow>}
          </tbody>
        </table>
      </div>
    </Panel>
  );
}

function WalletContent() {
  const { projectId } = useProject();
  const loader = useCallback(async (signal: AbortSignal) => {
    const [wallet, reconciliation] = await Promise.all([api.getWallet(projectId, signal), api.getReconciliation(projectId, signal)]);
    return { wallet, reconciliation };
  }, [projectId]);
  const { data, loading, error, reload } = useApiData(loader, Boolean(projectId));
  const [copied, setCopied] = useState(false);
  const [copyError, setCopyError] = useState('');

  const copyCredentialReference = async () => {
    if (!data) return;
    const ref = data.wallet.entries.find((entry) => entry.reference)?.reference ?? data.wallet.projectId;
    setCopyError('');
    try {
      await navigator.clipboard.writeText(ref);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopyError(`Reference: ${ref}`);
    }
  };

  return (
    <>
      <PageHeader title="Project wallet" description="Settled financial records, effective revenue rules, custody reconciliation, and manager withdrawals." actions={<Button variant="secondary" icon={RefreshCw} onClick={reload} loading={loading}>Refresh wallet</Button>} />
      {projectId && <ManagerPayouts projectId={projectId} />}
      {loading && <><div className="wallet-balance-grid">{[1, 2, 3].map((item) => <Panel key={item}><Skeleton rows={2} /></Panel>)}</div><Panel><Skeleton rows={6} /></Panel></>}
      {!loading && error && <StatePanel kind="error" title="Financial records unavailable" onRetry={reload}><p>{error}</p><p>Previously displayed balances are not presented as current.</p></StatePanel>}
      {!loading && data && <>
        <section className="wallet-hero">
          <div className="wallet-hero-head"><div><WalletCards size={21} /><span>Project balances</span></div><StatusBadge status={data.wallet.mode} /></div>
          <div className="wallet-hero-balances"><div className="mw-inp"><span className="mut">Tourism contributions</span><span className="mw-big">{formatAmount(data.wallet.balances.tourismContributions)}</span><small>Settled ledger entries</small></div><div className="mw-inp"><span className="mut">Carbon-credit sales</span><span className="mw-big green">{formatAmount(data.wallet.balances.carbonCreditSales)}</span><small>Settlement and custody records</small></div><div className="mw-inp"><span className="mut">Community share</span><span className="mw-big">{formatAmount(data.wallet.balances.communityShare)}</span><small>Calculated under effective rule</small></div></div>
          <div className="wallet-hero-foot"><span>Last updated {formatDate(data.wallet.lastImportedAt)}</span><span className="mono">Project · {data.wallet.projectId}</span><span>{data.wallet.mode === 'sandbox' ? '· Sandbox ledger — not a live network' : ''}</span></div>
        </section>

        <div className="wallet-detail-grid">
          <Panel title="Effective revenue rule" description="The configured rule and calculated amounts are displayed together; no universal split is assumed.">
            {data.wallet.revenueRule ? <div className="revenue-rule"><div className="rule-summary"><span className="rule-icon"><Scale size={22} /></span><div><strong>{data.wallet.revenueRule.label}</strong><span>Effective {formatDate(data.wallet.revenueRule.effectiveFrom)}</span></div><strong>{data.wallet.revenueRule.communityPercent}%<small> community</small></strong></div><div className="table-scroll"><table><thead><tr><th>Allocation</th><th>Rule</th><th>Calculated amount</th></tr></thead><tbody>{data.wallet.revenueRule.allocations.map((allocation) => <tr key={allocation.label}><td data-label="Allocation">{allocation.label}</td><td data-label="Rule">{allocation.percent}%</td><td data-label="Amount">{formatAmount(allocation.amount)}</td></tr>)}</tbody></table></div><span className="mono rule-id">Rule · {data.wallet.revenueRule.id}</span></div> : <StatePanel kind="empty" title="No effective revenue rule supplied"><p>Community share cannot be recalculated or explained until the project rule is available.</p></StatePanel>}
          </Panel>
          <Panel title="Custody reconciliation" description="Registry, ownership, serial, and financial mismatches remain visible.">
            <div className="reconciliation-summary"><span className={`reconciliation-icon reconciliation-${data.reconciliation.status}`}><Landmark size={23} /></span><div><strong>{titleCase(data.reconciliation.status)}</strong><span>Checked {formatDate(data.reconciliation.checkedAt)}</span></div><StatusBadge status={data.reconciliation.status} /></div>
            {data.reconciliation.issues.length ? <div className="reconciliation-issues">{data.reconciliation.issues.map((issue) => <div key={issue.id}><StatusBadge status={issue.severity} /><p>{issue.detail}</p></div>)}</div> : <StatePanel kind={data.reconciliation.status === 'reconciled' ? 'success' : 'empty'} title={data.reconciliation.status === 'reconciled' ? 'No reconciliation exceptions' : 'No issue details available'}><p>{data.reconciliation.status === 'reconciled' ? 'The backend reports that current financial and custody records reconcile.' : 'An unavailable or pending adapter must not be interpreted as reconciled.'}</p></StatePanel>}
          </Panel>
          <div className="wallet-credits">
            <Panel title="Income credential" description="Verifiable income for SACCO or gear-loan applications. BahariMRV proves earnings without exposing key material." action={<span className="count-label">Shareable reference</span>}>
              <div className="credential-card mw-card"><ShieldCheck size={20} /><div><strong>Verified income history</strong><p>Derived from settled marketplace trades; transferable references are recorded on the project ledger.</p>{copyError && <p className="field-help mono">{copyError}</p>}</div><Button variant="secondary" icon={Copy} onClick={() => void copyCredentialReference()}>{copied ? 'Copied' : 'Copy reference'}</Button></div>
            </Panel>
            <Panel title="Co-benefit contributor" description="Aggregated, anonymised income deltas attach as SDG co-benefits to carbon projects, supporting a price premium.">
              <div className="co-benefit mw-card"><WalletCards size={18} /><div><strong>Co-benefit contributor</strong><p>Anonymised income data feeds SDG co-benefits (synergy S-3) visible to buyers in the credits marketplace.</p></div></div>
            </Panel>
          </div>
        </div>

        <Panel title="Audit ledger" description="Source, status, timestamp, and references are preserved for every ledger entry." action={<span className="count-label">{data.wallet.entries.length} entries</span>}>
          <div className="table-scroll"><table className="ledger-table"><thead><tr><th>Entry</th><th>Source</th><th>Occurred</th><th>Status</th><th className="align-right">Amount</th></tr></thead><tbody>
            {data.wallet.entries.map((entry) => <tr key={entry.id}><td data-label="Entry"><div className="ledger-entry"><span>{entry.kind === 'tourism_contribution' ? <ArrowDownLeft size={16} /> : <ArrowUpRight size={16} />}</span><div><strong>{entry.description}</strong><small>{titleCase(entry.kind)} · <span className="mono">{entry.reference ?? entry.id}</span></small></div></div></td><td data-label="Source">{entry.source}</td><td data-label="Occurred">{formatDate(entry.occurredAt)}</td><td data-label="Status"><StatusBadge status={entry.status} /></td><td data-label="Amount" className="align-right amount-cell">{formatAmount(entry.amount)}</td></tr>)}
            {!data.wallet.entries.length && <EmptyTableRow colSpan={5}>No ledger entries recorded for this project yet.</EmptyTableRow>}
          </tbody></table></div>
          <div className="ledger-foot"><Download size={14} /><span>Financial evidence exports are generated by authorized proof and reporting workflows.</span></div>
        </Panel>
      </>}
    </>
  );
}

export function WalletPage() {
  return <ProjectGate><WalletContent /></ProjectGate>;
}
