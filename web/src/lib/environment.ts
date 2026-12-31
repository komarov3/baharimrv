import type { ProjectConditions } from '../types/api';

export function mergeConditionText(current: string, manuallyEdited: boolean, summary: string | undefined, force = false): string {
  if (!summary || !summary.trim()) return current;
  return force || !manuallyEdited || !current.trim() ? summary : current;
}

export function formatEnvironmentSnippet(conditions: ProjectConditions): string {
  const parts: string[] = [];
  if (conditions.tideSummary?.trim()) parts.push(`Tide: ${conditions.tideSummary}`);
  if (conditions.weatherSummary?.trim()) parts.push(`Weather: ${conditions.weatherSummary}`);
  if (!parts.length) return '';
  return `${parts.join('; ')} (Open-Meteo${conditions.fetchedAt ? `, ${conditions.fetchedAt}` : ''})`;
}

export function appendEnvironmentSnippet(existing: string, snippet: string, maxLength = 4000): string {
  const clean = snippet.trim();
  if (!clean || maxLength <= 0 || existing.includes(clean)) return existing;
  const combined = existing.trim() ? `${existing.trimEnd()}\n${clean}` : clean;
  return combined.length <= maxLength ? combined : combined.slice(0, maxLength);
}

export function conditionMeasurementFields(conditions: ProjectConditions | null): Record<string, string> {
  if (!conditions) return {};
  const fields: Record<string, string> = {};
  const source = conditions.weather?.source || conditions.tide?.source;
  if (source) fields.conditionsSource = source;
  if (conditions.fetchedAt) fields.conditionsFetchedAt = conditions.fetchedAt;
  const w = conditions.weather;
  if (w) {
    if (w.temperatureC != null) fields.temperatureC = w.temperatureC.toFixed(1);
    if (w.humidityPct != null) fields.humidityPct = String(w.humidityPct);
    if (w.windKph != null) fields.windKph = w.windKph.toFixed(1);
    if (w.precipitationMm != null) fields.precipitationMm = w.precipitationMm.toFixed(2);
    if (w.weatherText) fields.weatherText = w.weatherText;
  }
  const tide = conditions.tide;
  if (tide) {
    if (tide.seaLevelHeightM != null) fields.seaLevelHeightM = tide.seaLevelHeightM.toFixed(2);
    if (tide.state) fields.tideState = tide.state;
    if (tide.waveHeightM != null) fields.waveHeightM = tide.waveHeightM.toFixed(2);
    if (tide.seaSurfaceTempC != null) fields.seaSurfaceTempC = tide.seaSurfaceTempC.toFixed(1);
  }
  return fields;
}
