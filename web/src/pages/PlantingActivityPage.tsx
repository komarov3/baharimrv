import { useCallback, useRef, useState, type FormEvent } from 'react';
import { Leaf, Plus, RefreshCw } from 'lucide-react';
import { Link } from 'react-router-dom';
import { ProjectGate } from '../components/ProjectGate';
import { useProject } from '../components/ProjectContext';
import { Button, EmptyTableRow, InlineNotice, PageHeader, Panel, Skeleton, StatePanel, StatusBadge } from '../components/ui';
import { api } from '../lib/api';
import { conditionMeasurementFields, mergeConditionText } from '../lib/environment';
import { useApiData } from '../lib/useApiData';
import type { ProjectConditions } from '../types/api';

interface PlantingForm {
  plotId: string;
  title: string;
  activityType: string;
  methodologyVersion: string;
  reportingPeriodStart: string;
  reportingPeriodEnd: string;
  species: string;
  seedlingsPlanted: string;
  weather: string;
  tide: string;
  soil: string;
  notes: string;
}

const initialForm: PlantingForm = {
  plotId: '',
  title: '',
  activityType: 'planting',
  methodologyVersion: '',
  reportingPeriodStart: '',
  reportingPeriodEnd: '',
  species: '',
  seedlingsPlanted: '',
  weather: '',
  tide: '',
  soil: '',
  notes: '',
};

function shortDate(value?: string): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime()) || date.getFullYear() <= 1) return '—';
  return new Intl.DateTimeFormat('en-KE', { day: 'numeric', month: 'short', year: 'numeric' }).format(date);
}

export function PlantingActivityPage() {
  const { projectId } = useProject();
  const [form, setForm] = useState(initialForm);
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [conditions, setConditions] = useState<ProjectConditions | null>(null);
  const [conditionsLoading, setConditionsLoading] = useState(false);
  const [conditionsNote, setConditionsNote] = useState('');
  const [conditionsError, setConditionsError] = useState('');
  const manualEdits = useRef({ weather: false, tide: false });
  const requestSeq = useRef(0);

  const methodologiesLoader = useCallback((signal: AbortSignal) => api.getMethodologies(signal), []);
  const { data, loading, error: methodologiesError } = useApiData(methodologiesLoader, Boolean(projectId));

  const dashboardLoader = useCallback((signal: AbortSignal) => api.getDashboard(projectId, signal), [projectId]);
  const { data: dashboard, loading: dashboardLoading, error: dashboardError, reload: reloadDashboard } = useApiData(dashboardLoader, Boolean(projectId));

  const activitiesLoader = useCallback(async (signal: AbortSignal) => (await api.listActivities(projectId, signal)).items, [projectId]);
  const { data: activitiesData, loading: activitiesLoading, error: activitiesError, reload: reloadActivities } = useApiData(activitiesLoader, Boolean(projectId));

  const plots = dashboard?.plots ?? [];
  const plantingActivities = (activitiesData ?? []).filter((activity) => activity.activityType === 'planting');

  const update = (key: keyof PlantingForm, value: string) => setForm((current) => ({ ...current, [key]: value }));

  const fetchConditions = useCallback(async (targetPlotId: string, force: boolean) => {
    if (!projectId || !targetPlotId) {
      if (force) setConditionsError('Select a plot first to fetch its tide and weather.');
      return;
    }
    const seq = ++requestSeq.current;
    setConditionsLoading(true);
    setConditionsError('');
    try {
      const fetched = await api.getProjectConditions(projectId, { plotId: targetPlotId });
      if (seq !== requestSeq.current) return;
      setConditions(fetched);
      setForm((current) => ({
        ...current,
        weather: mergeConditionText(current.weather, manualEdits.current.weather, fetched.weatherSummary, force),
        tide: mergeConditionText(current.tide, manualEdits.current.tide, fetched.tideSummary, force),
      }));
      if (force) manualEdits.current = { weather: false, tide: false };
      if (fetched.weatherSummary && fetched.tideSummary) {
        setConditionsNote('Live tide and weather auto-filled from Open-Meteo models. Edit either field if your on-site reading differs.');
      } else if (fetched.tideSummary) {
        setConditionsNote('Live tide auto-filled; live weather is unavailable right now — enter weather manually.');
      } else if (fetched.weatherSummary) {
        setConditionsNote('Live weather auto-filled; live tide is unavailable right now — enter tide manually.');
      } else {
        setConditionsNote('No live condition summaries returned; enter conditions manually.');
      }
    } catch (cause) {
      if (seq !== requestSeq.current) return;
      setConditionsNote('');
      setConditionsError(cause instanceof Error ? `Live conditions unavailable: ${cause.message} Enter them manually or retry.` : 'Live tide and weather could not be fetched. Enter them manually or retry.');
    } finally {
      if (seq === requestSeq.current) setConditionsLoading(false);
    }
  }, [projectId]);

  const onPlotChange = (plotId: string) => {
    requestSeq.current += 1;
    manualEdits.current = { weather: false, tide: false };
    setConditions(null);
    setConditionsNote('');
    setConditionsError('');
    const label = plots.find((plot) => plot.id === plotId)?.label ?? '';
    setForm((current) => ({
      ...current,
      plotId,
      title: current.title.trim() || (label ? `Planting · ${label}` : current.title),
      weather: '',
      tide: '',
    }));
    if (plotId) void fetchConditions(plotId, false);
  };

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setError('');
    setNotice('');
    if (!projectId) return;
    if (!form.plotId || !form.methodologyVersion.trim() || !form.species.trim() || !form.seedlingsPlanted.trim()) {
      setError('Plot, methodology version, species, and seedlings planted are required.');
      return;
    }
    setCreating(true);
    try {
      const measurements: Record<string, unknown> = { ...conditionMeasurementFields(conditions) };
      const textFields: Array<[string, string]> = [
        ['species', form.species.trim()],
        ['seedlingsPlanted', form.seedlingsPlanted.trim()],
        ['weather', form.weather.trim()],
        ['tide', form.tide.trim()],
        ['soil', form.soil.trim()],
        ['notes', form.notes.trim()],
      ];
      for (const [key, value] of textFields) if (value) measurements[key] = value;

      const created = await api.createActivity(projectId, {
        plotId: form.plotId,
        title: form.title.trim(),
        activityType: form.activityType,
        methodologyVersion: form.methodologyVersion,
        reportingPeriodStart: form.reportingPeriodStart,
        reportingPeriodEnd: form.reportingPeriodEnd,
        measurements,
      });
      setForm((current) => ({
        ...current,
        plotId: '',
        title: '',
        species: '',
        seedlingsPlanted: '',
        weather: '',
        tide: '',
        soil: '',
        notes: '',
      }));
      requestSeq.current += 1;
      manualEdits.current = { weather: false, tide: false };
      setConditions(null);
      setConditionsNote('');
      setNotice(`Saved "${created.title || 'Planting activity'}" as a draft. Field monitors can now record survival against it.`);
      reloadActivities();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Failed to create planting activity.');
    } finally {
      setCreating(false);
    }
  };

  return (
    <ProjectGate>
      <>
        <PageHeader
          title="Planting activity"
          description="Create a planting activity bound to a plot. Tide and weather fill from live models when you choose a plot. Field monitors record survival against it during manual field visits."
          meta={<StatusBadge status="operate" label="Operate" />}
          actions={<Link className="button button-primary" to="/app/monitor"><Plus size={17} />Record field visit</Link>}
        />
        {loading && <div className="dashboard-grid"><Panel><Skeleton rows={4} /></Panel><Panel><Skeleton rows={3} /></Panel></div>}
        {!loading && methodologiesError && <StatePanel kind="error" title="Methodologies unavailable"><p>{methodologiesError}</p></StatePanel>}
        {!loading && !methodologiesError && <>
          <div className="planting-grid">
            <Panel title="New planting activity" description="Bound to one plot and one methodology version. Tide and weather auto-fill once you select a plot.">
              <form onSubmit={handleSubmit} className="planting-form">
                <div className="form-grid-2">
                  <div className="form-field"><label className="mw-ttl-xs">Plot</label><select required className="mw-inp" value={form.plotId} onChange={(e) => onPlotChange(e.target.value)}>
                    <option value="">{dashboardLoading ? 'Loading plots…' : 'Select plot'}</option>
                    {plots.map((plot) => <option key={plot.id} value={plot.id}>{plot.label}</option>)}
                  </select></div>
                  <div className="form-field"><label className="mw-ttl-xs">Activity type</label><input required className="mw-inp" value={form.activityType} onChange={(e) => update('activityType', e.target.value)} /></div>
                  <div className="form-field" style={{gridColumn: '1 / -1'}}><label className="mw-ttl-xs">Activity name <span className="optional">Optional · defaults to plot label</span></label><input className="mw-inp" maxLength={120} value={form.title} onChange={(e) => update('title', e.target.value)} placeholder="e.g. Planting · North shoreline P-14" /></div>
                  <div className="form-field"><label className="mw-ttl-xs">Species</label><input required className="mw-inp" value={form.species} onChange={(e) => update('species', e.target.value)} placeholder="e.g. Rhizophora mucronata" /></div>
                  <div className="form-field"><label className="mw-ttl-xs">Seedlings planted</label><input required type="number" className="mw-inp" min="1" value={form.seedlingsPlanted} onChange={(e) => update('seedlingsPlanted', e.target.value)} placeholder="e.g. 280" /></div>
                  <div className="form-field"><label className="mw-ttl-xs">Methodology version</label><select required className="mw-inp" value={form.methodologyVersion} onChange={(e) => update('methodologyVersion', e.target.value)}>
                    <option value="">Select methodology</option>
                    {(data?.items ?? []).map((methodology) => <option key={methodology.id} value={methodology.version}>{methodology.name} v{methodology.version}</option>)}
                  </select></div>
                  <div />
                  <div className="form-field"><label className="mw-ttl-xs">Reporting period start</label><input required type="date" className="mw-inp" value={form.reportingPeriodStart} onChange={(e) => update('reportingPeriodStart', e.target.value)} /></div>
                  <div className="form-field"><label className="mw-ttl-xs">Reporting period end</label><input required type="date" className="mw-inp" value={form.reportingPeriodEnd} onChange={(e) => update('reportingPeriodEnd', e.target.value)} /></div>
                </div>

                <div className="mw-card" style={{marginTop: 14}}>
                  <div className="button-row" style={{justifyContent: 'space-between', alignItems: 'center', marginBottom: 10}}>
                    <span className="mw-ttl-xs">Site conditions · live autofill</span>
                    <Button type="button" variant="secondary" icon={RefreshCw} onClick={() => void fetchConditions(form.plotId, true)} loading={conditionsLoading} disabled={conditionsLoading || !form.plotId} className="mw-btn">
                      {conditionsLoading ? 'Fetching…' : 'Autofill live'}
                    </Button>
                  </div>
                  <div className="form-grid-2">
                    <div className="form-field"><label className="mw-ttl-xs">Weather conditions</label><input className="mw-inp" value={form.weather} onChange={(e) => { manualEdits.current.weather = true; update('weather', e.target.value); }} placeholder="Select a plot to auto-fill, or enter weather" /></div>
                    <div className="form-field"><label className="mw-ttl-xs">Tide conditions</label><input className="mw-inp" value={form.tide} onChange={(e) => { manualEdits.current.tide = true; update('tide', e.target.value); }} placeholder="Select a plot to auto-fill, or enter tide state" /></div>
                    <div className="form-field"><label className="mw-ttl-xs">Soil / substrate</label><input className="mw-inp" value={form.soil} onChange={(e) => update('soil', e.target.value)} placeholder="e.g. Muddy tidal flat, firm sediment" /></div>
                    <div className="form-field"><label className="mw-ttl-xs">Notes</label><input className="mw-inp" value={form.notes} onChange={(e) => update('notes', e.target.value)} placeholder="Optional field notes" /></div>
                  </div>
                  {conditionsLoading && <p className="xs mut" style={{marginTop: 8}}>Fetching live tide and weather for the selected plot…</p>}
                  {!conditionsLoading && conditionsError && <p className="form-error" role="status" style={{marginTop: 8}}>{conditionsError}</p>}
                  {!conditionsLoading && !conditionsError && conditionsNote && <p className="xs mut" style={{marginTop: 8}}>{conditionsNote}</p>}
                  {!conditionsError && conditions?.attribution && <p className="xs mut" style={{marginTop: 4}}>Source: {conditions.attribution}{conditions.fetchedAt ? ` · fetched ${shortDate(conditions.fetchedAt)}` : ''}. Sea level is modelled height relative to mean sea level; salinity and soil require field measurement.</p>}
                  {dashboardError && <p className="form-error" role="alert" style={{marginTop: 8}}>Plots could not be loaded: {dashboardError} <button type="button" className="link-button" onClick={reloadDashboard}>Retry</button></p>}
                </div>

                {error && <p className="form-error" role="alert">{error}</p>}
                {notice && <InlineNotice tone="success" title="Planting activity saved">{notice}</InlineNotice>}
                <div className="button-row" style={{marginTop: 16}}>
                  <Button type="submit" icon={Leaf} loading={creating} disabled={creating || !plots.length} className="mw-btn mw-btn--g">{creating ? 'Creating…' : 'Create planting activity'}</Button>
                </div>
              </form>
            </Panel>
            <Panel title="Planting activities" description="Open, due, and completed planting activities for this project." action={<span className="count-label">Bound to monitoring records</span>}>
              {activitiesLoading && <Skeleton rows={4} />}
              {!activitiesLoading && activitiesError && <StatePanel kind="error" title="Activities unavailable" onRetry={reloadActivities}><p>{activitiesError}</p></StatePanel>}
              {!activitiesLoading && !activitiesError && <div className="table-scroll"><table className="ledger-table"><thead><tr><th>Activity</th><th>Plot</th><th>Species</th><th>Planted</th><th>Status</th><th className="align-right">Period</th></tr></thead><tbody>
                {plantingActivities.map((activity) => {
                  const plotLabel = plots.find((plot) => plot.id === activity.plotId)?.label ?? `${activity.plotId.slice(0, 8)}…`;
                  const species = typeof activity.measurements?.species === 'string' && activity.measurements.species ? activity.measurements.species : '—';
                  const planted = activity.measurements?.seedlingsPlanted != null && activity.measurements.seedlingsPlanted !== '' ? String(activity.measurements.seedlingsPlanted) : '—';
                  const start = shortDate(activity.reportingPeriodStart);
                  const end = shortDate(activity.reportingPeriodEnd);
                  const period = start === '—' && end === '—' ? 'Not set' : `${start} – ${end}`;
                  return <tr key={activity.id}>
                    <td data-label="Activity"><div className="ledger-entry"><Leaf size={14} /><div><strong>{activity.title || plotLabel}</strong><small>{activity.activityType} · {activity.methodologyVersion}</small></div></div></td>
                    <td data-label="Plot">{plotLabel}</td>
                    <td data-label="Species">{species}</td>
                    <td data-label="Planted">{planted}</td>
                    <td data-label="Status"><StatusBadge status={activity.status} /></td>
                    <td data-label="Period" className="align-right">{period}</td>
                  </tr>;
                })}
                {!plantingActivities.length && <EmptyTableRow colSpan={6}>No planting activities yet. Create one above to begin tracking survival.</EmptyTableRow>}
              </tbody></table></div>}
              <div className="planting-next">
                <span className="mw-chip green">Next: field visit</span><span className="optional">Record survival (alive / planted) during a manual field visit.</span>
              </div>
            </Panel>
          </div>
        </>}
      </>
    </ProjectGate>
  );
}
