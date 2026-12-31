import { useCallback, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { RefreshCw, Satellite, ShieldCheck, TrendingUp } from 'lucide-react';
import { ProjectGate } from '../components/ProjectGate';
import { useProject } from '../components/ProjectContext';
import { Button, InlineNotice, PageHeader, Panel, Skeleton, StatePanel, StatusBadge } from '../components/ui';
import { api } from '../lib/api';
import { formatDate } from '../lib/format';
import { useApiData } from '../lib/useApiData';
import type { CreditBatch } from '../types/api';

type StageTone = 'ok' | 'wip' | 'todo';

// One stage of the pipeline, derived only from values the API returned. The tone
// never upgrades: DESIGN.md's Honest State Rule forbids pending, sandbox, or
// unavailable readings from being drawn as verified ones.
interface PipelineStage {
  ordinal: number;
  title: string;
  detail: string;
  tone: StageTone;
  icon?: typeof Satellite;
}

function plural(count: number, singular: string) {
  return `${count} ${singular}${count === 1 ? '' : 's'}`;
}

// ProjectRow.verificationState is the backend's own rollup of the project's
// activities, so the audit stage reports that value rather than a guess. An
// unrecognised state falls through to "todo" with the raw value shown.
function auditStage(verificationState: string | undefined): { tone: StageTone; detail: string } {
  switch (verificationState) {
    case 'verified': return { tone: 'ok', detail: 'Independently verified by a verifier decision' };
    case 'achieved_unverified': return { tone: 'wip', detail: 'Manager attested · awaiting an independent verifier' };
    case 'in_progress': return { tone: 'wip', detail: 'Verification in progress' };
    case 'rejected': return { tone: 'todo', detail: 'Rejected by the independent verifier' };
    case 'disputed': return { tone: 'todo', detail: 'Decision disputed' };
    case 'not_started': return { tone: 'todo', detail: 'No verification requested yet' };
    case undefined: return { tone: 'todo', detail: 'Verification state unavailable for this project' };
    default: return { tone: 'todo', detail: `Verification state: ${verificationState}` };
  }
}

function issuanceStage(batches: CreditBatch[] | null, error: string, chainMode: string): { tone: StageTone; detail: string } {
  if (error) return { tone: 'todo', detail: 'Registry batches could not be loaded' };
  if (batches === null) return { tone: 'wip', detail: 'Loading registry batches' };
  if (batches.length === 0) return { tone: 'todo', detail: 'No credit batch recorded for this project' };
  // A batch counts as minted only with a registry issuance identifier and a
  // ledger reference. Neither the registry adapter nor the chain adapter may be
  // in sandbox mode, because a sandbox reference names no public record.
  const publicLedger = chainMode !== 'sandbox';
  const minted = batches.filter((batch) => Boolean(
    batch.registryIssuanceId && (batch.chainTxRef || batch.chainCreditObjectId) && batch.adapterMode !== 'sandbox',
  ));
  const registry = batches[0].registryName || 'Registry name not recorded';
  if (minted.length === 0) {
    return { tone: 'todo', detail: `${plural(batches.length, 'batch')} recorded, none minted · ${registry}` };
  }
  if (!publicLedger) {
    return { tone: 'wip', detail: `${plural(minted.length, 'batch')} minted while the chain adapter is in sandbox mode · no public ledger record` };
  }
  return { tone: 'ok', detail: `${plural(minted.length, 'batch')} of ${batches.length} minted · ${registry}` };
}

export function SatelliteMonitoringPage() {
  const { projectId, rows } = useProject();

  const loader = useCallback((signal: AbortSignal) => api.getDashboard(projectId, signal), [projectId]);
  const { data, loading, error, reload } = useApiData(loader, Boolean(projectId));
  const batchLoader = useCallback((signal: AbortSignal) => api.getProjectCreditBatches(projectId, signal), [projectId]);
  const { data: batchData, error: batchError, loading: batchesLoading } = useApiData(batchLoader, Boolean(projectId));

  // The project's own row comes from the register ProjectProvider already loaded
  // via GET /api/v1/projects, so the audit stage costs no extra request.
  const row = rows.find((candidate) => candidate.id === projectId);

  const stages = useMemo<PipelineStage[]>(() => {
    if (!data) return [];
    const matched = data.plots.filter((plot) => plot.ndvi != null).length;
    const sandboxSatellite = data.ndvi.adapterMode === 'sandbox';
    const satellite: { tone: StageTone; detail: string } = sandboxSatellite
      ? { tone: 'wip', detail: `${matched} of ${data.plots.length} plots matched by the sandbox adapter · not an independent observation` }
      : data.ndvi.status === 'available' && matched > 0
        ? { tone: 'ok', detail: `${matched} of ${data.plots.length} plots matched${data.ndvi.acquiredAt ? ` · acquired ${formatDate(data.ndvi.acquiredAt)}` : ''}` }
        : data.ndvi.status === 'pending'
          ? { tone: 'wip', detail: 'Awaiting a satellite scene for this project' }
          : { tone: 'todo', detail: 'Satellite feed unavailable · no NDVI tile matched' };
    const issuance = issuanceStage(batchesLoading ? null : batchData?.batches ?? null, batchError, data.chainMode);
    const audit = auditStage(row?.verificationState);
    return [
      {
        ordinal: 1,
        title: 'Field data recorded',
        icon: ShieldCheck,
        tone: row && row.seedlingsPlanted > 0 ? 'ok' : 'todo',
        detail: row
          ? `${plural(data.plots.length, 'plot')} registered · ${row.seedlingsPlanted.toLocaleString()} seedlings logged${row.latestMrvAt ? ` · latest ${formatDate(row.latestMrvAt)}` : ''}`
          : `${plural(data.plots.length, 'plot')} registered · field record totals unavailable`,
      },
      { ordinal: 2, title: 'Satellite corroboration', icon: Satellite, ...satellite },
      { ordinal: 3, title: 'Third-party audit', icon: ShieldCheck, ...audit },
      { ordinal: 4, title: 'Registry issuance → mint', ...issuance },
    ];
  }, [data, row, batchData, batchError, batchesLoading]);

  return (
    <ProjectGate>
      <>
        <PageHeader
          title="Satellite monitoring"
          description="NDVI tiles matched to project plots as corroborating evidence. Field evidence always precedes satellite claims."
          meta={data ? <StatusBadge status={data.ndvi.adapterMode === 'sandbox' ? 'sandbox' : data.ndvi.status === 'available' ? 'measured' : 'pending'} label={data.ndvi.adapterMode === 'sandbox' ? 'Sandbox satellite adapter' : data.ndvi.provider || data.ndvi.source || (data.ndvi.status === 'available' ? 'Satellite feed active' : 'Satellite feed pending')} /> : undefined}
          actions={<Link className="button button-secondary" to="/app/dashboard"><ShieldCheck size={17} />Back to project</Link>}
        />
        {loading && <div className="dashboard-grid"><Panel className="span-8"><Skeleton rows={5} /></Panel><Panel className="span-4"><Skeleton rows={3} /></Panel></div>}
        {!loading && error && <StatePanel kind="error" title="Satellite data unavailable" onRetry={reload}><p>{error}</p></StatePanel>}
        {!loading && data && <>
          <div className="satellite-grid">
            <Panel title="Satellite status" description="Provider mode and NDVI availability for this project." className="mw-card">
              <div className="mw-inp" style={{flexDirection:'column',gap:4}}>
                <span className="mw-ttl-xs">Adapter mode</span><strong>{data.ndvi.adapterMode === 'sandbox' ? 'Sandbox adapter' : data.ndvi.status === 'available' ? 'Live provider feed' : data.ndvi.status === 'pending' ? 'Awaiting scene' : 'Unavailable'}</strong>
                <span className="mw-ttl-xs">NDVI status</span><strong>{data.ndvi.status}</strong>
                <span className="mw-ttl-xs">Source</span><strong>{data.ndvi.provider || data.ndvi.source || 'No satellite source recorded'}</strong>
                <span className="mw-ttl-xs">Acquired</span><strong>{formatDate(data.ndvi.acquiredAt)}</strong>
              </div>
              <InlineNotice tone={data.ndvi.adapterMode === 'sandbox' ? 'warning' : 'info'} title={data.ndvi.adapterMode === 'sandbox' ? 'Satellite adapter in sandbox mode' : 'Corroborating evidence, not proof on its own'}>
                {data.ndvi.adapterMode === 'sandbox'
                  ? 'The satellite adapter is running in sandbox mode and its figures are not independent satellite observations. Payments use the configured M-Pesa and Stripe rails.'
                  : 'Matched NDVI tiles corroborate field observations and do not by themselves claim verified impact. Payments use the configured M-Pesa and Stripe rails.'}
              </InlineNotice>
            </Panel>
            <Panel title="Tile match &amp; NDVI summary" description="Plots with NDVI values and the project-level NDVI summary." className="mw-card">
              <div className="mw-grid2">
                <div className="mw-card"><div className="mw-icn cyan"><Satellite size={15} /></div><div><strong>{data.plots.filter((plot) => plot.ndvi != null).length} of {data.plots.length} plots matched</strong><span className="xs mut">{data.ndvi.sceneId || data.ndvi.provider || 'No scene identifier recorded'}</span></div></div>
                <div className="mw-card"><div className="mw-icn green"><TrendingUp size={15} /></div><div><strong>{data.ndvi.meanNdvi != null ? `Mean NDVI ${data.ndvi.meanNdvi.toFixed(3)}` : 'Mean NDVI unavailable'}</strong><span className="xs mut">{data.ndvi.changePct != null ? `${data.ndvi.changePct >= 0 ? '+' : ''}${data.ndvi.changePct.toFixed(1)}% vs prior summary` : 'No prior comparison recorded'}</span></div></div>
              </div>
            </Panel>
            <Panel title="Plot NDVI detail" description="Per-plot NDVI values and corroboration status." className="mw-card">
              <div className="table-scroll"><table className="ledger-table"><thead><tr><th>Plot</th><th>Species</th><th>NDVI</th><th>Tile match</th><th className="align-right">Status</th></tr></thead><tbody>
                {data.plots.map((plot) => <tr key={plot.id}><td data-label="Plot"><div className="ledger-entry"><div><strong>{plot.label}</strong><small>Plot · {plot.status}</small></div></div></td><td data-label="Species">—</td><td data-label="NDVI">{plot.ndvi?.toFixed(2) ?? '—'}</td><td data-label="Tile match">{plot.ndvi != null ? 'Matched' : 'Pending'}</td><td data-label="Status" className="align-right"><StatusBadge status={plot.ndvi != null ? 'measured' : 'pending'} /></td></tr>)}
              </tbody></table></div>
            </Panel>
          </div>

          <Panel title="Verification pipeline" description="Field data → satellite corroboration → independent audit → registry issuance. Each stage reflects the records the API returned for this project." className="mw-card">
            {stages.map((stage, index) => (
              <div key={stage.ordinal}>
                {index > 0 && <div className="mw-st-line"></div>}
                <div className="mw-step">
                  <div className={`mw-st-ic mw-st-${stage.tone}`}>
                    {stage.tone === 'ok' && stage.icon ? <stage.icon size={14} /> : stage.ordinal}
                  </div>
                  <div className="mw-grow">
                    <div className="b">{stage.title}</div>
                    <div className="xs mut">{stage.detail}</div>
                  </div>
                  <StatusBadge status={stage.tone === 'ok' ? 'verified' : stage.tone === 'wip' ? 'in_progress' : 'not_started'} label={stage.tone === 'ok' ? 'Complete' : stage.tone === 'wip' ? 'In progress' : 'Not reached'} />
                </div>
              </div>
            ))}
          </Panel>

          <div className="satellite-actions">
            <Button variant="secondary" icon={RefreshCw} onClick={reload} loading={loading} className="mw-btn">Refresh satellite data</Button>
            <Link className="mw-btn mw-btn--g" to="/app/verification"><ShieldCheck size={17} />Open verification pipeline</Link>
          </div>
        </>}
      </>
    </ProjectGate>
  );
}
