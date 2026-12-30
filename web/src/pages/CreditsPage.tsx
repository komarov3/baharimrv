import { useCallback, useEffect, useMemo, useState, type ChangeEvent, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { ArrowUpRight, Award, Check, Coins, Download, Leaf, LockKeyhole, Plus, RefreshCw, Send, ShieldCheck, ShoppingCart, Upload } from 'lucide-react';
import { useAuth } from '../auth/AuthContext';
import { Button, FormError, InlineNotice, PageHeader, Panel, Skeleton, StatePanel, StatusBadge } from '../components/ui';
import { api } from '../lib/api';
import { compareDecimal, isPositiveDecimal, multiplyDecimal } from '../lib/decimal';
import { formatAmount, formatDate, formatQuantity, networkName } from '../lib/format';
import { useApiData } from '../lib/useApiData';
import type { CreditBatch, CreditHolding, ForwardOrder, MarketplaceListing, MarketplaceOrder, ProjectRow, PurchaseResult, ResaleListing, RetirementResult, TransferResult } from '../types/api';

type Tab = 'market' | 'holdings' | 'sell';
type SortKey = 'vintage_desc' | 'price_asc' | 'price_desc' | 'tonnes_desc';

function canPurchase(listing: MarketplaceListing): boolean {
  return listing.productType === 'registry_issued' && listing.registry.status === 'reconciled' && listing.mode !== 'unavailable';
}

function RetirementCertificate({ retirement }: { retirement: RetirementResult }) {
  const complete = retirement.status === 'completed';
  return (
    <section className={`retirement-certificate ${complete ? '' : 'certificate-pending'}`} aria-labelledby="retirement-title">
      <div className="certificate-top"><div className="certificate-seal"><Award size={27} /></div><StatusBadge status={retirement.status} /><StatusBadge status={retirement.mode} /></div>
      <span className="certificate-kicker">BAHARIMRV / REGISTRY RETIREMENT</span>
      <h2 id="retirement-title">{complete ? 'Retirement certificate' : 'Retirement reconciliation record'}</h2>
      <p>{complete ? 'Registry retirement and BahariMRV provenance are recorded for this certificate.' : retirement.detail ?? 'This is not a completed certificate. Registry and chain references must reconcile before completion.'}</p>
      <strong className="certificate-quantity">{formatQuantity(retirement.quantityTonnes)}</strong>
      <dl><div><dt>Retirement ID</dt><dd className="mono">{retirement.id}</dd></div><div><dt>Credit batch</dt><dd className="mono">{retirement.batchId}</dd></div><div><dt>Registry serial reference</dt><dd className="mono">{retirement.registrySerialReference ?? 'Pending'}</dd></div><div><dt>Registry certificate</dt><dd className="mono">{retirement.registryCertificateReference ?? 'Pending'}</dd></div><div><dt>{retirement.chainNetwork ? `${networkName(retirement.chainNetwork)} reference` : 'Ledger reference'}</dt><dd className="mono">{retirement.chainReference ?? 'Pending'}</dd></div><div><dt>Retired at</dt><dd>{formatDate(retirement.retiredAt)}</dd></div></dl>
      {retirement.explorerUrl && <a href={retirement.explorerUrl} target="_blank" rel="noreferrer">Inspect ledger provenance <ArrowUpRight size={15} /></a>}
    </section>
  );
}


function PendingPaymentPanel({ orderId, checkoutUrl, provider, onPaid }: { orderId: string; checkoutUrl?: string; provider?: string; onPaid: () => void }) {
  const [checking, setChecking] = useState(false);
  const [message, setMessage] = useState('');

  const check = async () => {
    setChecking(true);
    setMessage('');
    try {
      const order = await api.getPaymentOrder(orderId);
      if (order.status === 'paid') {
        onPaid();
      } else if (order.status === 'failed' || order.status === 'expired') {
        setMessage(order.failureReason || `Payment ${order.status}. Reserved credits were released.`);
      } else {
        setMessage(`Payment is still ${order.status}. Complete the charge with your provider, then check again.`);
      }
    } catch (cause) {
      setMessage(cause instanceof Error ? cause.message : 'Could not check payment status.');
    } finally {
      setChecking(false);
    }
  };

  return (
    <div style={{ marginTop: 12, display: 'flex', flexDirection: 'column', gap: 10, maxWidth: 420 }}>
      {checkoutUrl ? (
        <>
          <p>Complete card payment in Stripe Checkout. Credits transfer only after Stripe confirms the payment.</p>
          <a className="button button-primary" href={checkoutUrl} target="_blank" rel="noreferrer">Open secure checkout <ArrowUpRight size={15} /></a>
        </>
      ) : (
        <p>Check your phone for the {provider === 'mpesa' ? 'M-Pesa STK prompt and enter your PIN' : 'provider payment prompt'}. Credits are held and transfer only after payment is verified.</p>
      )}
      <Button variant="secondary" onClick={() => void check()} loading={checking}>Check payment status</Button>
      {message && <p className="field-help">{message}</p>}
    </div>
  );
}

export function CreditsPage() {
  const { user } = useAuth();
  const [searchParams] = useSearchParams();
  const canSell = user?.role === 'project_manager' || user?.role === 'platform_administrator';
  const initialTabParam = searchParams.get('tab');
  const initialTab: Tab = initialTabParam === 'sell' && canSell ? 'sell' : initialTabParam === 'holdings' ? 'holdings' : 'market';
  const [tab, setTab] = useState<Tab>(initialTab);

  // Market filters & debounced search
  const [searchInput, setSearchInput] = useState('');
  const [debouncedSearch, setDebouncedSearch] = useState('');
  const [productFilter, setProductFilter] = useState('');
  const [sortBy, setSortBy] = useState<SortKey>('vintage_desc');

  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedSearch(searchInput.trim()), 300);
    return () => window.clearTimeout(timer);
  }, [searchInput]);

  const loader = useCallback(
    (signal: AbortSignal) => api.getListings({ search: debouncedSearch || undefined, productType: productFilter || undefined }, signal),
    [debouncedSearch, productFilter],
  );
  const { data, loading, error, reload } = useApiData(loader);

  // Resale marketplace state
  const [resales, setResales] = useState<ResaleListing[]>([]);
  const [resaleBuyError, setResaleBuyError] = useState('');
  const [resaleBuyNotice, setResaleBuyNotice] = useState('');
  const [resalePhone, setResalePhone] = useState('');
  const [resaleOrder, setResaleOrder] = useState<{ orderId: string; checkoutUrl?: string; provider?: string } | null>(null);
  const [resaleBuyPassword, setResaleBuyPassword] = useState('');
  const [resaleBuyQty, setResaleBuyQty] = useState<Record<string, string>>({});

  const loadResales = useCallback(async () => {
    try {
      const res = await api.getResales();
      setResales(res.resales ?? []);
    } catch {
      // Non-fatal secondary view
    }
  }, []);

  useEffect(() => {
    if (tab === 'market') { void loadResales(); }
  }, [tab, loadResales]);

  // Purchase & forward reservation state
  const [selectedId, setSelectedId] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [password, setPassword] = useState('');
  const [forwardNotes, setForwardNotes] = useState('');
  const [purchaseKey, setPurchaseKey] = useState(() => crypto.randomUUID());
  const [purchaseLoading, setPurchaseLoading] = useState(false);
  const [purchaseError, setPurchaseError] = useState('');
  const [purchase, setPurchase] = useState<PurchaseResult | null>(null);
  const [methodChoice, setMethodChoice] = useState<'mpesa' | 'stripe' | null>(null);
  const [paymentPhone, setPaymentPhone] = useState('');
  const [forwardSuccess, setForwardSuccess] = useState<ForwardOrder | null>(null);

  // Retirement state
  const [retireBatch, setRetireBatch] = useState('');
  const [retireQuantity, setRetireQuantity] = useState('1');
  const [retireReason, setRetireReason] = useState('');
  const [retirePassword, setRetirePassword] = useState('');
  const [retireKey, setRetireKey] = useState(() => crypto.randomUUID());
  const [retireLoading, setRetireLoading] = useState(false);
  const [retireError, setRetireError] = useState('');
  const [retirement, setRetirement] = useState<RetirementResult | null>(null);

  // Holdings, orders, forward orders, transfer & resale creation state
  const [holdings, setHoldings] = useState<CreditHolding[]>([]);
  const [orders, setOrders] = useState<MarketplaceOrder[]>([]);
  const [forwardOrders, setForwardOrders] = useState<ForwardOrder[]>([]);
  const [portfolioLoading, setPortfolioLoading] = useState(false);
  const [portfolioError, setPortfolioError] = useState('');
  const [transferBatch, setTransferBatch] = useState('');
  const [transferEmail, setTransferEmail] = useState('');
  const [transferQty, setTransferQty] = useState('1');
  const [transferPassword, setTransferPassword] = useState('');
  const [transferKey, setTransferKey] = useState(() => crypto.randomUUID());
  const [transferLoading, setTransferLoading] = useState(false);
  const [transferError, setTransferError] = useState('');
  const [transferResult, setTransferResult] = useState<TransferResult | null>(null);
  const [resaleBatch, setResaleBatch] = useState('');
  const [resaleQty, setResaleQty] = useState('1');
  const [resalePrice, setResalePrice] = useState('');
  const [resaleCurrency, setResaleCurrency] = useState('USD');
  const [resaleError, setResaleError] = useState('');
  const [resaleNotice, setResaleNotice] = useState('');
  const [myResales, setMyResales] = useState<ResaleListing[]>([]);

  // Seller / Supply-side state
  const [projects, setProjects] = useState<ProjectRow[]>([]);
  const [sellerProjectId, setSellerProjectId] = useState(searchParams.get('projectId') ?? '');
  const [projectBatches, setProjectBatches] = useState<CreditBatch[]>([]);
  const [projectListings, setProjectListings] = useState<MarketplaceListing[]>([]);
  const [projectForwardOrders, setProjectForwardOrders] = useState<ForwardOrder[]>([]);
  const [priceDrafts, setPriceDrafts] = useState<Record<string, string>>({});
  const [currencyDrafts, setCurrencyDrafts] = useState<Record<string, string>>({});
  const [sellerLoading, setSellerLoading] = useState(false);
  const [sellerError, setSellerError] = useState('');
  const [sellerNotice, setSellerNotice] = useState('');

  // Batch registration form
  const [activityId, setActivityId] = useState('');
  const [registryName, setRegistryName] = useState('');
  const [registryIssuanceId, setRegistryIssuanceId] = useState('');
  const [vintage, setVintage] = useState(String(new Date().getFullYear()));
  const [serialStart, setSerialStart] = useState('');
  const [serialEnd, setSerialEnd] = useState('');
  const [batchQty, setBatchQty] = useState('');
  const [batchSaving, setBatchSaving] = useState(false);

  // Listing creation form
  const [listBatchId, setListBatchId] = useState('');
  const [listProductType, setListProductType] = useState<'registry_issued' | 'forward'>('registry_issued');
  const [listPrice, setListPrice] = useState('');
  const [listCurrency, setListCurrency] = useState('USD');
  const [listStatus, setListStatus] = useState<'draft' | 'active'>('active');
  const [listSaving, setListSaving] = useState(false);

  const loadPortfolio = useCallback(async () => {
    setPortfolioLoading(true);
    setPortfolioError('');
    try {
      const [h, o, f, mr] = await Promise.all([api.getHoldings(), api.getOrders(), api.getForwardOrders(), api.getMyResales()]);
      setHoldings(h.holdings ?? []);
      setOrders(o.orders ?? []);
      setForwardOrders(f.orders ?? []);
      setMyResales(mr.resales ?? []);
    } catch (cause) {
      setPortfolioError(cause instanceof Error ? cause.message : 'Could not load holdings and orders.');
    } finally {
      setPortfolioLoading(false);
    }
  }, []);

  const loadSellerProjects = useCallback(async () => {
    if (!canSell) return;
    try {
      const table = await api.getProjects();
      const rows = table.rows ?? [];
      setProjects(rows);
      if (rows.length > 0 && !sellerProjectId) {
        setSellerProjectId(rows[0].id);
      }
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not load managed projects.');
    }
  }, [canSell, sellerProjectId]);

  const loadSellerInventory = useCallback(async (projectId: string) => {
    if (!projectId) return;
    setSellerLoading(true);
    setSellerError('');
    try {
      const [b, l, fo] = await Promise.all([
        api.getProjectCreditBatches(projectId),
        api.getProjectListings(projectId),
        api.getProjectForwardOrders(projectId),
      ]);
      setProjectBatches(b.batches ?? []);
      setProjectListings(l.listings ?? []);
      setProjectForwardOrders(fo.orders ?? []);
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not load project credit inventory.');
    } finally {
      setSellerLoading(false);
    }
  }, []);

  useEffect(() => {
    if (tab === 'holdings') { void loadPortfolio(); }
    if (tab === 'sell') { void loadSellerProjects(); }
  }, [tab, loadPortfolio, loadSellerProjects]);

  useEffect(() => {
    if (tab === 'sell' && sellerProjectId) { void loadSellerInventory(sellerProjectId); }
  }, [tab, sellerProjectId, loadSellerInventory]);

  const listings = useMemo(() => {
    const items = [...(data?.listings ?? [])];
    items.sort((a, b) => {
      switch (sortBy) {
        case 'price_asc': return compareDecimal(a.pricePerTonne.amount, b.pricePerTonne.amount);
        case 'price_desc': return compareDecimal(b.pricePerTonne.amount, a.pricePerTonne.amount);
        case 'tonnes_desc': return compareDecimal(b.availableTonnes, a.availableTonnes);
        default: return Number(b.vintage) - Number(a.vintage);
      }
    });
    return items;
  }, [data, sortBy]);

  const selected = listings.find((listing) => listing.id === selectedId) ?? listings.find(canPurchase) ?? listings[0];
  const total = useMemo(() => {
    if (!selected || !isPositiveDecimal(quantity)) return null;
    try { return { amount: multiplyDecimal(quantity, selected.pricePerTonne.amount), currency: selected.pricePerTonne.currency }; }
    catch { return null; }
  }, [quantity, selected]);
  const chosenMethod: 'mpesa' | 'stripe' = methodChoice ?? (selected?.pricePerTonne.currency === 'KES' ? 'mpesa' : 'stripe');
  const sandbox = selected?.mode === 'sandbox' || purchase?.mode === 'sandbox' || retirement?.mode === 'sandbox';

  const buy = async (event: FormEvent) => {
    event.preventDefault();
    if (!selected) { setPurchaseError('Select a listing.'); return; }
    if (!isPositiveDecimal(quantity)) { setPurchaseError('Enter a quantity greater than zero.'); return; }
    if (!password) { setPurchaseError('Confirm your password to authorise this request.'); return; }
    setPurchaseLoading(true);
    setPurchaseError('');
    setForwardSuccess(null);
    setPurchase(null);
    try {
      if (selected.productType === 'forward') {
        const receipt = await api.stepUp(password, 'forward_reservation');
        const created = await api.createForwardOrder({
          listingId: selected.id,
          quantityTonnes: quantity,
          notes: forwardNotes.trim(),
          stepUpCode: receipt.stepUpCode,
          idempotencyKey: purchaseKey,
        });
        setForwardSuccess(created);
        setForwardNotes('');
        setPassword('');
        setPurchaseKey(crypto.randomUUID());
        return;
      }
      if (!canPurchase(selected)) { setPurchaseError('This inventory is not reconciled registry-issued credit available for purchase.'); return; }
      if (compareDecimal(quantity, selected.availableTonnes) > 0) { setPurchaseError(`Enter no more than ${selected.availableTonnes} tonnes.`); return; }
      const receipt = await api.stepUp(password, 'marketplace_purchase');
      const result = await api.purchase({
        listingId: selected.id,
        quantityTonnes: quantity,
        stepUpCode: receipt.stepUpCode,
        idempotencyKey: purchaseKey,
        paymentMethod: chosenMethod,
        phoneNumber: chosenMethod === 'mpesa' ? (paymentPhone.trim() || undefined) : undefined,
      });
      setPurchase(result);
      if (result.status === 'confirmed' || result.status === 'transferred') {
        setRetireBatch(result.batchId);
        setRetireQuantity(result.quantityTonnes);
      }
      setPassword('');
      setPurchaseKey(crypto.randomUUID());
      reload();
    } catch (cause) {
      setPurchaseError(cause instanceof Error ? cause.message : 'Request could not be completed.');
      setPassword('');
    }
    finally { setPurchaseLoading(false); }
  };

  const buyResale = async (resale: ResaleListing) => {
    const qty = resaleBuyQty[resale.id]?.trim() || resale.availableTonnes;
    if (!resaleBuyPassword) { setResaleBuyError('Enter your password above to authorize a resale purchase.'); return; }
    setResaleBuyError('');
    setResaleBuyNotice('');
    try {
      const receipt = await api.stepUp(resaleBuyPassword, 'marketplace_purchase');
      const method: 'mpesa' | 'stripe' = resale.pricePerTonne.currency === 'KES' ? 'mpesa' : 'stripe';
      const res = await api.purchaseResale(resale.id, {
        quantityTonnes: qty,
        stepUpCode: receipt.stepUpCode,
        idempotencyKey: crypto.randomUUID(),
        paymentMethod: method,
        phoneNumber: method === 'mpesa' ? (resalePhone.trim() || undefined) : undefined,
      });
      setResaleBuyPassword('');
      if (res.status === 'pending_payment') {
        setResaleOrder({ orderId: res.paymentOrderId ?? res.id, checkoutUrl: res.checkoutUrl, provider: res.paymentProvider });
        setResaleBuyNotice(`Reserved ${formatQuantity(res.quantityTonnes)} from resale listing. Complete payment to receive custody.`);
      } else if (res.status === 'payment_failed') {
        setResaleBuyError(res.detail || 'Resale payment failed.');
      } else {
        setResaleOrder(null);
        setResaleBuyNotice(`Acquired ${formatQuantity(res.quantityTonnes)} from resale listing.`);
        await loadResales();
      }
    } catch (cause) {
      setResaleBuyError(cause instanceof Error ? cause.message : 'Could not complete resale purchase.');
      setResaleBuyPassword('');
    }
  };

  const retire = async (event: FormEvent) => {
    event.preventDefault();
    if (!retireBatch.trim() || !retireReason.trim()) { setRetireError('Credit batch and retirement reason are required.'); return; }
    if (!isPositiveDecimal(retireQuantity)) { setRetireError('Retirement quantity must be greater than zero.'); return; }
    if (!retirePassword) { setRetireError('Confirm your password to authorise this retirement.'); return; }
    setRetireLoading(true);
    setRetireError('');
    try {
      const receipt = await api.stepUp(retirePassword, 'credit_retirement');
      const result = await api.retire(retireBatch.trim(), { quantityTonnes: retireQuantity, reason: retireReason.trim(), stepUpCode: receipt.stepUpCode, idempotencyKey: retireKey });
      setRetirement(result);
      setRetirePassword('');
      setRetireKey(crypto.randomUUID());
      reload();
      if (tab === 'holdings') { void loadPortfolio(); }
    } catch (cause) { setRetireError(cause instanceof Error ? cause.message : 'Retirement could not be submitted.'); setRetirePassword(''); }
    finally { setRetireLoading(false); }
  };

  const transfer = async (event: FormEvent) => {
    event.preventDefault();
    if (!transferBatch.trim() || !transferEmail.trim()) { setTransferError('Batch ID and recipient email are required.'); return; }
    if (!isPositiveDecimal(transferQty)) { setTransferError('Transfer quantity must be greater than zero.'); return; }
    if (!transferPassword) { setTransferError('Confirm your password to authorise this transfer.'); return; }
    setTransferLoading(true);
    setTransferError('');
    setTransferResult(null);
    try {
      const receipt = await api.stepUp(transferPassword, 'credit_transfer');
      const result = await api.transferCredits(transferBatch.trim(), {
        recipientEmail: transferEmail.trim(),
        quantityTonnes: transferQty,
        stepUpCode: receipt.stepUpCode,
        idempotencyKey: transferKey,
      });
      setTransferResult(result);
      setTransferPassword('');
      setTransferEmail('');
      setTransferKey(crypto.randomUUID());
      await loadPortfolio();
    } catch (cause) {
      setTransferError(cause instanceof Error ? cause.message : 'Transfer could not be completed.');
      setTransferPassword('');
    } finally {
      setTransferLoading(false);
    }
  };

  const saveBlob = (blob: Blob, filename: string) => {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  };

  const downloadReceipt = async (purchaseId: string) => {
    try {
      const blob = await api.downloadPurchaseReceipt(purchaseId, 'pdf');
      saveBlob(blob, `receipt-${purchaseId}.pdf`);
    } catch (cause) {
      setPortfolioError(cause instanceof Error ? cause.message : 'Could not download receipt.');
    }
  };

  const downloadCertificate = async (batchId: string, filename?: string) => {
    try {
      const blob = await api.downloadBatchCertificate(batchId);
      saveBlob(blob, filename || `certificate-${batchId}.pdf`);
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not download certificate.');
    }
  };

  const listForResale = async (event: FormEvent) => {
    event.preventDefault();
    setResaleError('');
    setResaleNotice('');
    try {
      await api.createResale({
        batchId: resaleBatch.trim(),
        quantityTonnes: resaleQty.trim(),
        pricePerTonne: resalePrice.trim(),
        currency: resaleCurrency.trim().toUpperCase(),
      });
      setResaleNotice('Resale listing published.');
      setResalePrice('');
      await loadResales();
    } catch (cause) {
      setResaleError(cause instanceof Error ? cause.message : 'Could not publish resale listing.');
    }
  };

  const registerBatch = async (event: FormEvent) => {
    event.preventDefault();
    if (!sellerProjectId) { setSellerError('Select a project first.'); return; }
    setBatchSaving(true);
    setSellerError('');
    setSellerNotice('');
    try {
      const created = await api.createCreditBatch(sellerProjectId, {
        activityId: activityId.trim() || undefined,
        registryName: registryName.trim(),
        registryIssuanceId: registryIssuanceId.trim(),
        vintage: Number(vintage),
        serialStart: serialStart.trim(),
        serialEnd: serialEnd.trim(),
        quantityTonnes: batchQty.trim(),
      });
      setSellerNotice(`Batch ${created.registryIssuanceId} registered and awaiting reconciliation.`);
      setListBatchId(created.id);
      setActivityId('');
      setRegistryName('');
      setRegistryIssuanceId('');
      setSerialStart('');
      setSerialEnd('');
      setBatchQty('');
      await loadSellerInventory(sellerProjectId);
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not register credit batch.');
    } finally {
      setBatchSaving(false);
    }
  };

  const uploadCertificate = async (batchId: string, event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (!file) return;
    setSellerError('');
    setSellerNotice('');
    try {
      const updated = await api.uploadBatchCertificate(batchId, file);
      setSellerNotice(`Certificate "${updated.certificateName}" attached.`);
      await loadSellerInventory(sellerProjectId);
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Certificate upload failed.');
    }
  };

  const publishListing = async (event: FormEvent) => {
    event.preventDefault();
    if (!listBatchId.trim()) { setSellerError('Select a registered credit batch to list.'); return; }
    setListSaving(true);
    setSellerError('');
    setSellerNotice('');
    try {
      const created = await api.createListing({
        batchId: listBatchId.trim(),
        productType: listProductType,
        pricePerTonne: listPrice.trim(),
        currency: listCurrency.trim().toUpperCase(),
        status: listStatus,
      });
      setSellerNotice(`Listing created (${created.status}) at ${formatAmount(created.pricePerTonne)} / tCO2e.`);
      setListPrice('');
      await loadSellerInventory(sellerProjectId);
      reload();
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not create listing.');
    } finally {
      setListSaving(false);
    }
  };

  const changeListingStatus = async (listingId: string, status: 'active' | 'paused' | 'delisted') => {
    setSellerError('');
    setSellerNotice('');
    try {
      await api.updateListing(listingId, { status });
      setSellerNotice(`Listing updated to ${status}.`);
      await loadSellerInventory(sellerProjectId);
      reload();
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not update listing status.');
    }
  };

  const saveListingPrice = async (listingId: string) => {
    const pricePerTonne = priceDrafts[listingId]?.trim();
    const currency = currencyDrafts[listingId]?.trim().toUpperCase();
    if (!pricePerTonne) { setSellerError('Enter a price per tonne.'); return; }
    setSellerError('');
    setSellerNotice('');
    try {
      await api.updateListing(listingId, { pricePerTonne, currency: currency || undefined });
      setSellerNotice('Listing price updated.');
      await loadSellerInventory(sellerProjectId);
      reload();
    } catch (cause) {
      setSellerError(cause instanceof Error ? cause.message : 'Could not update listing price.');
    }
  };

  return (
    <>
      <PageHeader
        title="Blue-carbon credits"
        description="Browse inventory, reserve forward credits, trade resales, list project batches, and retire owned serials."
        meta={<StatusBadge status={sandbox ? 'sandbox' : 'registry'} label={sandbox ? 'Sandbox environment' : 'Registry-backed only'} />}
        actions={<Button variant="secondary" icon={RefreshCw} onClick={() => { reload(); if (tab === 'market') void loadResales(); if (tab === 'holdings') void loadPortfolio(); if (tab === 'sell' && sellerProjectId) void loadSellerInventory(sellerProjectId); }} loading={loading}>Refresh inventory</Button>}
      />

      <div style={{ display: 'flex', gap: '8px', marginBottom: '16px', flexWrap: 'wrap' }} role="tablist" aria-label="Marketplace sections">
        <Button variant={tab === 'market' ? 'primary' : 'secondary'} onClick={() => setTab('market')}>Marketplace</Button>
        <Button variant={tab === 'holdings' ? 'primary' : 'secondary'} onClick={() => setTab('holdings')}>My holdings &amp; orders</Button>
        {canSell && <Button variant={tab === 'sell' ? 'primary' : 'secondary'} onClick={() => setTab('sell')}>List credits</Button>}
      </div>

      {sandbox && <InlineNotice tone="info" title="Sandbox transaction boundary">Purchases, settlements, custody changes, and retirements in this environment are test operations. They are not live financial or registry claims.</InlineNotice>}

      {tab === 'market' && <>
        <Panel title="Filter &amp; sort inventory">
          <div className="form-grid form-grid-2">
            <div className="field">
              <label htmlFor="market-search">Search</label>
              <input id="market-search" value={searchInput} onChange={(event) => setSearchInput(event.target.value)} placeholder="Project name, registry, vintage, or batch ID" />
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
              <div className="field">
                <label htmlFor="market-product-type">Product type</label>
                <select id="market-product-type" value={productFilter} onChange={(event) => setProductFilter(event.target.value)}>
                  <option value="">All products</option>
                  <option value="registry_issued">Registry-issued</option>
                  <option value="forward">Forward (pre-issuance)</option>
                </select>
              </div>
              <div className="field">
                <label htmlFor="market-sort">Sort by</label>
                <select id="market-sort" value={sortBy} onChange={(event) => setSortBy(event.target.value as SortKey)}>
                  <option value="vintage_desc">Newest vintage</option>
                  <option value="price_asc">Lowest price</option>
                  <option value="price_desc">Highest price</option>
                  <option value="tonnes_desc">Most available</option>
                </select>
              </div>
            </div>
          </div>
        </Panel>

        {loading && <Panel><Skeleton rows={6} label="Loading reconciled marketplace inventory" /></Panel>}
        {!loading && error && <StatePanel kind="error" title="Marketplace inventory unavailable" onRetry={reload}><p>{error}</p><p>No inventory or price has been substituted for registry-backed data.</p></StatePanel>}
        {!loading && data && <>
          {!listings.length ? <StatePanel kind="empty" title="No listings match your filters"><p>Verified achievements do not automatically create credits. Inventory appears after a project manager lists a credit batch.</p></StatePanel> : <div className="market-layout">
            <Panel className="market-inventory mw-card" title="Available inventory" description="Availability reconciles registry serials with internal custody, not chain supply alone.">
              <div className="listing-grid">{listings.map((listing) => <button key={listing.id} className={`listing-card mw-card ${selected?.id === listing.id ? 'is-selected' : ''}`} onClick={() => { setSelectedId(listing.id); setMethodChoice(null); setPurchase(null); setForwardSuccess(null); }} aria-pressed={selected?.id === listing.id}>
                <div className="listing-top"><StatusBadge status={listing.mode} /><StatusBadge status={listing.productType === 'forward' ? 'forward' : listing.registry.status} label={listing.productType === 'forward' ? 'Forward reservation' : listing.registry.status === 'reconciled' ? 'Registry reconciled' : listing.registry.status} /></div>
                <div className="listing-project"><span className="listing-leaf"><Leaf size={19} /></span><div><strong>{listing.projectName}</strong><span>{listing.vintage} vintage · {listing.registry.name}</span></div></div>
                <div className="listing-supply"><strong>{listing.availableTonnes}</strong><span>tCO₂e available</span></div>
                <div className="co-benefits">{listing.coBenefits.map((benefit) => <span key={benefit}><Check size={12} />{benefit}</span>)}</div>
                <div className="listing-price"><span>{listing.productType === 'registry_issued' ? 'Issued credit price' : 'Forward product · pre-issuance'}</span><strong>{formatAmount(listing.pricePerTonne)}<small> / tCO₂e</small></strong></div>
              </button>)}</div>
            </Panel>
            <Panel className="purchase-panel mw-card" title={selected?.productType === 'forward' ? 'Reserve forward credits' : 'Purchase issued credits'} description="The enabled payment and custody adapter determines the returned status.">
              {selected ? <form onSubmit={buy} className="purchase-form">
                <div className="purchase-selection"><span>Selected batch</span><strong>{selected.projectName}</strong><small className="mono">{selected.batchId}</small></div>
                <div className="field"><label className="mw-ttl-xs" htmlFor="purchase-quantity">Quantity</label><div className="input-unit"><input id="purchase-quantity" inputMode="decimal" className="mw-inp" value={quantity} onChange={(event) => setQuantity(event.target.value)} required /><span>tCO₂e</span></div></div>
                {selected.productType === 'forward' && (
                  <div className="field"><label className="mw-ttl-xs" htmlFor="forward-notes">Reservation notes</label><input id="forward-notes" className="mw-inp" value={forwardNotes} onChange={(e) => setForwardNotes(e.target.value)} placeholder="Optional delivery or off-take notes" /></div>
                )}
                {selected.productType !== 'forward' && (
                  <>
                    <div className="field">
                      <label className="mw-ttl-xs" htmlFor="purchase-method">Payment method</label>
                      <select id="purchase-method" className="mw-inp" value={chosenMethod} onChange={(e) => setMethodChoice(e.target.value as 'mpesa' | 'stripe')}>
                        <option value="mpesa" disabled={selected.pricePerTonne.currency !== 'KES'}>M-Pesa (KES STK push)</option>
                        <option value="stripe">Stripe Checkout (card / international)</option>
                      </select>
                    </div>
                    {chosenMethod === 'mpesa' && (
                      <div className="field"><label className="mw-ttl-xs" htmlFor="purchase-phone">M-Pesa phone</label><input id="purchase-phone" className="mw-inp" value={paymentPhone} onChange={(e) => setPaymentPhone(e.target.value)} placeholder="0712 345 678 or 254712345678" /><p className="field-help">Leave blank to use your saved M-Pesa payout phone.</p></div>
                    )}
                  </>
                )}
                <div className="purchase-total"><span>Calculated total <small>Decimal arithmetic</small></span><strong>{total ? formatAmount(total) : 'Enter a valid quantity'}</strong></div>
                {selected.registry.reference && <div className="registry-reference mw-row"><ShieldCheck size={16} /><span className="grow">Registry reference</span><strong className="mono">{selected.registry.reference}</strong></div>}
                <div className="field"><label className="mw-ttl-xs" htmlFor="purchase-password">Confirm your password</label><p className="field-help">Mints a single-use ticket for this request only.</p><input id="purchase-password" type="password" autoComplete="current-password" className="mw-inp" value={password} onChange={(event) => setPassword(event.target.value)} required /></div>
                <FormError message={purchaseError} />
                <Button icon={ShoppingCart} loading={purchaseLoading} disabled={selected.productType === 'registry_issued' && !canPurchase(selected)} className="mw-btn mw-btn--g">
                  {selected.productType === 'forward' ? 'Reserve forward credits' : selected.mode === 'sandbox' ? 'Submit sandbox purchase' : 'Purchase registry credits'}
                </Button>
                {selected.productType === 'registry_issued' && !canPurchase(selected) && <p className="field-help">Purchase is blocked until this is reconciled, registry-issued inventory with an enabled adapter.</p>}
                <p className="secure-caption"><LockKeyhole size={13} />Idempotent request · card details are entered only on Stripe Checkout</p>
              </form> : <StatePanel kind="empty" title="Select a listing"><p>Choose an inventory item to review its price and settlement state.</p></StatePanel>}
            </Panel>
          </div>}
          {forwardSuccess && <InlineNotice tone="warning" title="Forward reservation recorded (not an issued credit)">Reserved {formatQuantity(forwardSuccess.quantity)} under ID {forwardSuccess.id}. No credits are issued until registry reconciliation completes.</InlineNotice>}
          {purchase && (
            <section className="transaction-result" aria-live="polite">
              <div><Coins size={22} /><div><span>{purchase.mode === 'sandbox' ? 'Sandbox purchase response' : 'Purchase response'}</span><h2>{purchase.status === 'confirmed' || purchase.status === 'transferred' ? 'Payment verified and custody recorded' : purchase.status === 'pending_payment' ? 'Awaiting payment' : purchase.status === 'payment_failed' ? 'Payment not completed' : 'Purchase status'}</h2></div><StatusBadge status={purchase.status} /></div>
              <dl><div><dt>Purchase ID</dt><dd className="mono">{purchase.id}</dd></div><div><dt>Quantity</dt><dd>{formatQuantity(purchase.quantityTonnes)}</dd></div><div><dt>Total</dt><dd>{formatAmount(purchase.total)}</dd></div><div><dt>Custody reference</dt><dd className="mono">{purchase.custodyReference ?? 'Pending payment'}</dd></div><div><dt>Settlement reference</dt><dd className="mono">{purchase.settlementReference ?? 'Pending payment'}</dd></div></dl>
              {purchase.detail && <p className="field-help">{purchase.detail}</p>}
              {purchase.status === 'pending_payment' && purchase.paymentOrderId && (
                <PendingPaymentPanel
                  orderId={purchase.paymentOrderId}
                  checkoutUrl={purchase.checkoutUrl}
                  provider={purchase.paymentProvider}
                  onPaid={() => { setPurchase({ ...purchase, status: 'confirmed' }); void loadPortfolio(); reload(); }}
                />
              )}
            </section>
          )}
        </>}

        {resales.length > 0 && (
          <Panel title="Secondary resale listings" description="Peer-to-peer credits offered by existing holders.">
            {resaleBuyError && <InlineNotice tone="danger" title="Resale purchase failed">{resaleBuyError}</InlineNotice>}
            {resaleBuyNotice && <InlineNotice tone="success" title="Resale completed">{resaleBuyNotice}</InlineNotice>}
            <div className="field" style={{ maxWidth: '300px', marginBottom: '12px' }}>
              <label htmlFor="resale-password">Password to authorize resale purchase</label>
              <input id="resale-password" type="password" value={resaleBuyPassword} onChange={(e) => setResaleBuyPassword(e.target.value)} />
            </div>
            <div className="field" style={{ maxWidth: '300px', marginBottom: '12px' }}>
              <label htmlFor="resale-phone">M-Pesa phone (for KES resale listings)</label>
              <input id="resale-phone" className="mw-inp" value={resalePhone} onChange={(e) => setResalePhone(e.target.value)} placeholder="0712 345 678 (optional if saved)" />
            </div>
            {resaleOrder && (
              <InlineNotice tone="info" title="Resale payment pending">
                Complete payment to receive custody.
                <PendingPaymentPanel orderId={resaleOrder.orderId} checkoutUrl={resaleOrder.checkoutUrl} provider={resaleOrder.provider} onPaid={() => { setResaleOrder(null); setResaleBuyNotice('Payment verified. Resale custody transferred.'); void loadResales(); }} />
              </InlineNotice>
            )}
            <div style={{ display: 'flex', flexDirection: 'column', gap: '10px' }}>
              {resales.map((r) => (
                <div key={r.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                  <div>
                    <strong>{r.projectName} · {r.vintage}</strong>
                    <div className="xs mut">{r.registryName} · {formatQuantity(r.availableTonnes)} remaining · {formatAmount(r.pricePerTonne)} / tCO₂e</div>
                  </div>
                  <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
                    <input style={{ width: '90px' }} inputMode="decimal" placeholder={r.availableTonnes} value={resaleBuyQty[r.id] ?? ''} onChange={(e) => setResaleBuyQty((prev) => ({ ...prev, [r.id]: e.target.value }))} />
                    <Button variant="secondary" onClick={() => buyResale(r)}>Buy resale</Button>
                  </div>
                </div>
              ))}
            </div>
          </Panel>
        )}
      </>}

      {tab === 'holdings' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
          {portfolioError && <InlineNotice tone="danger" title="Could not load portfolio">{portfolioError}</InlineNotice>}
          <Panel title="My credit holdings" description="Derived from custody events recorded for your account.">
            {portfolioLoading ? <Skeleton rows={4} label="Loading holdings" /> : holdings.length === 0 ? (
              <StatePanel kind="empty" title="No credits held"><p>Purchased or transferred credit batches appear here.</p></StatePanel>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
                {holdings.map((h) => (
                  <div key={h.batchId} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                    <div>
                      <strong>{h.projectName}</strong>
                      <div className="xs mut">{h.vintage} · {h.registryName} · <span className="mono">{h.serialStart}–{h.serialEnd}</span></div>
                      <div className="xs mono">{h.batchId}</div>
                    </div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
                      <strong>{formatQuantity(h.ownedTonnes)}</strong>
                      <StatusBadge status={h.reconciled ? 'reconciled' : h.adapterMode} />
                      <Button variant="secondary" onClick={() => { setRetireBatch(h.batchId); setRetireQuantity(h.ownedTonnes); setTransferBatch(h.batchId); setTransferQty(h.ownedTonnes); setResaleBatch(h.batchId); setResaleQty(h.ownedTonnes); }}>Select</Button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </Panel>

          <Panel title="Transfer owned credits" description="Secondary custody transfer to another registered account.">
            <form onSubmit={transfer} className="retire-form">
              <div className="form-grid form-grid-2">
                <div className="field"><label htmlFor="transfer-batch">Owned credit batch ID</label><input id="transfer-batch" value={transferBatch} onChange={(e) => setTransferBatch(e.target.value)} required /></div>
                <div className="field"><label htmlFor="transfer-email">Recipient email</label><input id="transfer-email" type="email" value={transferEmail} onChange={(e) => setTransferEmail(e.target.value)} required /></div>
                <div className="field"><label htmlFor="transfer-qty">Quantity (tCO₂e)</label><input id="transfer-qty" inputMode="decimal" value={transferQty} onChange={(e) => setTransferQty(e.target.value)} required /></div>
                <div className="field"><label htmlFor="transfer-password">Confirm your password</label><input id="transfer-password" type="password" autoComplete="current-password" value={transferPassword} onChange={(e) => setTransferPassword(e.target.value)} required /></div>
              </div>
              <FormError message={transferError} />
              {transferResult && <InlineNotice tone="success" title="Transfer recorded">{formatQuantity(transferResult.quantityTonnes)} transferred to {transferResult.recipientEmail}.</InlineNotice>}
              <Button icon={Send} loading={transferLoading}>Submit transfer</Button>
            </form>
          </Panel>

          <Panel title="List owned credits for resale" description="Offer part of your holdings to other registered buyers.">
            <form onSubmit={listForResale} className="retire-form">
              <div className="form-grid form-grid-2">
                <div className="field"><label htmlFor="resale-batch">Owned batch ID</label><input id="resale-batch" value={resaleBatch} onChange={(e) => setResaleBatch(e.target.value)} required /></div>
                <div className="field"><label htmlFor="resale-qty">Quantity (tCO₂e)</label><input id="resale-qty" inputMode="decimal" value={resaleQty} onChange={(e) => setResaleQty(e.target.value)} required /></div>
                <div className="field"><label htmlFor="resale-price">Price per tonne</label><input id="resale-price" inputMode="decimal" value={resalePrice} onChange={(e) => setResalePrice(e.target.value)} placeholder="32.00" required /></div>
                <div className="field"><label htmlFor="resale-currency">Currency (ISO)</label><input id="resale-currency" maxLength={3} value={resaleCurrency} onChange={(e) => setResaleCurrency(e.target.value.toUpperCase())} required /></div>
              </div>
              {resaleError && <InlineNotice tone="danger" title="Could not list resale">{resaleError}</InlineNotice>}
              {resaleNotice && <InlineNotice tone="success" title="Resale listed">{resaleNotice}</InlineNotice>}
              <Button icon={Plus}>Publish resale listing</Button>
            </form>
          </Panel>

          {myResales.length > 0 && (
            <Panel title="My resale listings" description="Manage your secondary market listings. Active and paused listings lock tonnes against transfer or retirement.">
              <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                {myResales.map((r) => (
                  <div key={r.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                    <div>
                      <strong>{r.projectName} · {r.vintage}</strong>
                      <div className="xs mut">{formatQuantity(r.availableTonnes)} / {formatQuantity(r.quantityTonnes)} · {formatAmount(r.pricePerTonne)} / tCO₂e</div>
                    </div>
                    <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
                      <StatusBadge status={r.status} />
                      {r.status === 'paused' && <Button variant="secondary" onClick={async () => { await api.updateResale(r.id, 'active'); await loadPortfolio(); }}>Activate</Button>}
                      {r.status === 'active' && <Button variant="secondary" onClick={async () => { await api.updateResale(r.id, 'paused'); await loadPortfolio(); }}>Pause</Button>}
                      {r.status !== 'delisted' && r.status !== 'sold_out' && <Button variant="secondary" onClick={async () => { await api.updateResale(r.id, 'delisted'); await loadPortfolio(); }}>Delist</Button>}
                    </div>
                  </div>
                ))}
              </div>
            </Panel>
          )}

          <Panel title="Order history" description="Purchases submitted by your account.">
            {portfolioLoading ? <Skeleton rows={3} label="Loading orders" /> : orders.length === 0 ? (
              <StatePanel kind="empty" title="No orders yet"><p>Completed and pending purchases appear here.</p></StatePanel>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '10px' }}>
                {orders.map((o) => (
                  <div key={o.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                    <div>
                      <strong>{o.projectName}</strong>
                      <div className="xs mut">{o.vintage} · {formatDate(o.createdAt)} · <span className="mono">{o.settlementReference ?? o.id}</span></div>
                    </div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
                      <span>{formatQuantity(o.quantityTonnes)}</span>
                      <strong>{formatAmount(o.total)}</strong>
                      <StatusBadge status={o.status} />
                      <Button variant="secondary" icon={Download} onClick={() => downloadReceipt(o.id)}>Receipt</Button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </Panel>

          {forwardOrders.length > 0 && (
            <Panel title="Forward reservations" description="Pre-issuance reservations. Not settled credits.">
              <div style={{ display: 'flex', flexDirection: 'column', gap: '10px' }}>
                {forwardOrders.map((f) => (
                  <div key={f.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                    <div>
                      <strong className="mono">{f.id.slice(0, 8)}</strong>
                      <div className="xs mut">{formatQuantity(f.quantity)} · {f.currency} {f.grossAmount} · {formatDate(f.createdAt)}</div>
                    </div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                      <StatusBadge status={f.status} />
                      {f.status === 'reserved' && <Button variant="secondary" onClick={async () => { await api.cancelForwardOrder(f.id); await loadPortfolio(); }}>Cancel</Button>}
                    </div>
                  </div>
                ))}
              </div>
            </Panel>
          )}
        </div>
      )}

      {tab === 'sell' && canSell && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
          {sellerError && <InlineNotice tone="danger" title="Listing action failed">{sellerError}</InlineNotice>}
          {sellerNotice && <InlineNotice tone="success" title="Updated">{sellerNotice}</InlineNotice>}

          <Panel title="Project credit inventory" description="Register registry issuance batches and manage marketplace listings for your project.">
            <div className="field" style={{ maxWidth: '420px', marginBottom: '12px' }}>
              <label htmlFor="seller-project">Project</label>
              <select id="seller-project" value={sellerProjectId} onChange={(e) => setSellerProjectId(e.target.value)}>
                {projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
              </select>
            </div>
            {sellerLoading ? <Skeleton rows={3} label="Loading project batches" /> : (
              <>
                <h3 style={{ fontSize: '14px', margin: '12px 0 8px' }}>Registered batches ({projectBatches.length})</h3>
                {projectBatches.length === 0 ? <p className="field-help">No batches registered yet for this project.</p> : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '8px', marginBottom: '16px' }}>
                    {projectBatches.map((b) => (
                      <div key={b.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                        <div>
                          <strong>{b.registryName} · {b.vintage}</strong>
                          <div className="xs mono">{b.registryIssuanceId} · {b.serialStart}–{b.serialEnd}</div>
                          {b.certificateName && <div className="xs mut">Certificate: {b.certificateName}</div>}
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                          <span>{b.availableQuantity} / {b.quantity} tCO₂e</span>
                          <StatusBadge status={b.reconciledAt ? 'reconciled' : 'pending_reconciliation'} label={b.reconciledAt ? 'Reconciled' : 'Pending reconciliation'} />
                          <label className="button button-secondary" style={{ display: 'inline-flex', alignItems: 'center', gap: '4px', cursor: 'pointer', padding: '6px 10px' }}>
                            <Upload size={14} />Certificate
                            <input type="file" accept="application/pdf,image/*" hidden onChange={(e) => uploadCertificate(b.id, e)} />
                          </label>
                          {b.certificateName && <Button variant="secondary" icon={Download} onClick={() => downloadCertificate(b.id, b.certificateName)}>Download</Button>}
                          <Button variant="secondary" onClick={() => setListBatchId(b.id)}>Use in listing</Button>
                        </div>
                      </div>
                    ))}
                  </div>
                )}

                <h3 style={{ fontSize: '14px', margin: '12px 0 8px' }}>Project listings ({projectListings.length})</h3>
                {projectListings.length === 0 ? <p className="field-help">No listings created yet for this project.</p> : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                    {projectListings.map((l) => (
                      <div key={l.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                        <div>
                          <strong>{l.productType === 'registry_issued' ? 'Registry-issued' : 'Forward'} · {formatAmount(l.pricePerTonne)} / tCO₂e</strong>
                          <div className="xs mono">{l.id} · batch {l.batchId}</div>
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                          <StatusBadge status={l.status} />
                          <input style={{ width: '78px' }} placeholder={l.pricePerTonne.amount} value={priceDrafts[l.id] ?? ''} onChange={(e) => setPriceDrafts((prev) => ({ ...prev, [l.id]: e.target.value }))} />
                          <input style={{ width: '54px' }} maxLength={3} placeholder={l.pricePerTonne.currency} value={currencyDrafts[l.id] ?? ''} onChange={(e) => setCurrencyDrafts((prev) => ({ ...prev, [l.id]: e.target.value.toUpperCase() }))} />
                          <Button variant="secondary" onClick={() => saveListingPrice(l.id)}>Save price</Button>
                          {l.status !== 'active' && l.status !== 'sold_out' && <Button variant="secondary" onClick={() => changeListingStatus(l.id, 'active')}>Activate</Button>}
                          {l.status === 'active' && <Button variant="secondary" onClick={() => changeListingStatus(l.id, 'paused')}>Pause</Button>}
                          {l.status !== 'delisted' && l.status !== 'sold_out' && <Button variant="secondary" onClick={() => changeListingStatus(l.id, 'delisted')}>Delist</Button>}
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </>
            )}
          </Panel>

          <Panel title="Register credit batch" description="New batches start as pending reconciliation until verified by an administrator or live registry adapter.">
            <form onSubmit={registerBatch} className="retire-form">
              <div className="form-grid form-grid-2">
                <div className="field"><label htmlFor="batch-registry">Registry name</label><input id="batch-registry" value={registryName} onChange={(e) => setRegistryName(e.target.value)} placeholder="e.g. Verra VCS, Plan Vivo" required /></div>
                <div className="field"><label htmlFor="batch-issuance">Issuance ID</label><input id="batch-issuance" value={registryIssuanceId} onChange={(e) => setRegistryIssuanceId(e.target.value)} placeholder="External issuance reference" required /></div>
                <div className="field"><label htmlFor="batch-activity">Verified activity ID (optional)</label><input id="batch-activity" value={activityId} onChange={(e) => setActivityId(e.target.value)} placeholder="Prevents double-minting same activity" /></div>
                <div className="field"><label htmlFor="batch-vintage">Vintage year</label><input id="batch-vintage" type="number" min={2000} value={vintage} onChange={(e) => setVintage(e.target.value)} required /></div>
                <div className="field"><label htmlFor="batch-qty">Quantity (tCO₂e)</label><input id="batch-qty" inputMode="decimal" value={batchQty} onChange={(e) => setBatchQty(e.target.value)} placeholder="100.000000" required /></div>
                <div className="field"><label htmlFor="batch-serial-start">Serial start</label><input id="batch-serial-start" value={serialStart} onChange={(e) => setSerialStart(e.target.value)} required /></div>
                <div className="field"><label htmlFor="batch-serial-end">Serial end</label><input id="batch-serial-end" value={serialEnd} onChange={(e) => setSerialEnd(e.target.value)} required /></div>
              </div>
              <Button icon={Plus} loading={batchSaving}>Register batch</Button>
            </form>
          </Panel>

          <Panel title="Create marketplace listing" description="Publish or save a draft listing for a registered credit batch. Reconciled live batches become purchasable; others display as pending or forward.">
            <form onSubmit={publishListing} className="retire-form">
              <div className="form-grid form-grid-2">
                <div className="field">
                  <label htmlFor="list-batch">Credit batch</label>
                  <select id="list-batch" value={listBatchId} onChange={(e) => setListBatchId(e.target.value)} required>
                    <option value="">Select a batch</option>
                    {projectBatches.map((b) => <option key={b.id} value={b.id}>{b.registryName} · {b.registryIssuanceId} ({b.availableQuantity} tCO₂e)</option>)}
                  </select>
                </div>
                <div className="field">
                  <label htmlFor="list-product">Product type</label>
                  <select id="list-product" value={listProductType} onChange={(e) => setListProductType(e.target.value as 'registry_issued' | 'forward')}>
                    <option value="registry_issued">Registry-issued</option>
                    <option value="forward">Forward (pre-issuance)</option>
                  </select>
                </div>
                <div className="field"><label htmlFor="list-price">Price per tonne</label><input id="list-price" inputMode="decimal" value={listPrice} onChange={(e) => setListPrice(e.target.value)} placeholder="35.00" required /></div>
                <div className="field"><label htmlFor="list-currency">Currency (ISO)</label><input id="list-currency" maxLength={3} value={listCurrency} onChange={(e) => setListCurrency(e.target.value.toUpperCase())} required /></div>
                <div className="field">
                  <label htmlFor="list-status">Initial status</label>
                  <select id="list-status" value={listStatus} onChange={(e) => setListStatus(e.target.value as 'draft' | 'active')}>
                    <option value="active">Active</option>
                    <option value="draft">Draft</option>
                  </select>
                </div>
              </div>
              <Button icon={Coins} loading={listSaving}>Create listing</Button>
            </form>
          </Panel>

          {projectForwardOrders.length > 0 && (
            <Panel title="Incoming forward reservations" description="Mark reserved orders fulfilled once the underlying credit batch is reconciled.">
              <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                {projectForwardOrders.map((f) => (
                  <div key={f.id} className="mw-card" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
                    <div>
                      <strong className="mono">{f.id.slice(0, 8)}</strong>
                      <div className="xs mut">{formatQuantity(f.quantity)} · {f.currency} {f.grossAmount} · batch <span className="mono">{f.batchId.slice(0, 8)}</span></div>
                    </div>
                    <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
                      <StatusBadge status={f.status} />
                      {f.status === 'reserved' && (
                        <Button variant="secondary" onClick={async () => {
                          try {
                            await api.fulfillForwardOrder(f.id);
                            setSellerNotice(`Forward order ${f.id.slice(0, 8)} marked fulfilled.`);
                            await loadSellerInventory(sellerProjectId);
                          } catch (cause) {
                            setSellerError(cause instanceof Error ? cause.message : 'Could not fulfill forward order.');
                          }
                        }}>Mark fulfilled</Button>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            </Panel>
          )}
        </div>
      )}

      <div className="retirement-layout">
        <Panel title="Retire owned credits" description="Retirement locks serials, waits for registry confirmation, and records corresponding provenance.">
          <form className="retire-form" onSubmit={retire}>
            <div className="form-grid form-grid-2"><div className="field"><label htmlFor="retire-batch">Owned credit batch ID</label><input id="retire-batch" value={retireBatch} onChange={(event) => setRetireBatch(event.target.value)} required /></div><div className="field"><label htmlFor="retire-quantity">Quantity</label><div className="input-unit"><input id="retire-quantity" inputMode="decimal" value={retireQuantity} onChange={(event) => setRetireQuantity(event.target.value)} required /><span>tCO₂e</span></div></div></div>
            <div className="field"><label htmlFor="retire-reason">Retirement reason</label><textarea id="retire-reason" rows={3} value={retireReason} onChange={(event) => setRetireReason(event.target.value)} placeholder="Purpose and beneficiary statement for the registry record" required /></div>
            <div className="field"><label htmlFor="retire-password">Confirm your password</label><p className="field-help">Mints a single-use ticket for this retirement only.</p><input id="retire-password" type="password" autoComplete="current-password" value={retirePassword} onChange={(event) => setRetirePassword(event.target.value)} required /></div>
            <FormError message={retireError} />
            <Button icon={Award} loading={retireLoading}>Submit retirement</Button>
          </form>
        </Panel>
        {retirement ? <RetirementCertificate retirement={retirement} /> : <div className="certificate-placeholder"><Award size={28} /><h2>No retirement selected</h2><p>A certificate appears only from the backend response. Partial registry or chain failure produces a reconciliation record, never a false completed certificate.</p></div>}
      </div>
    </>
  );
}
