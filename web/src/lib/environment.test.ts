import { describe, expect, it } from 'vitest';
import { appendEnvironmentSnippet, conditionMeasurementFields, formatEnvironmentSnippet, mergeConditionText } from './environment';
import type { ProjectConditions } from '../types/api';

const sample: ProjectConditions = {
  latitude: -4.0532,
  longitude: 39.6741,
  fetchedAt: '2026-12-31T08:00:00Z',
  weather: { temperatureC: 31.14, humidityPct: 71, windKph: 14.52, precipitationMm: 0.125, source: 'open-meteo' },
  tide: { seaLevelHeightM: 0.856, state: 'Rising tide (flood)', waveHeightM: 0.51, seaSurfaceTempC: 28.94, source: 'open-meteo' },
  weatherSummary: 'Mainly clear, 31.1°C, 71% humidity',
  tideSummary: 'Rising tide (flood), sea level +0.86 m MSL',
  attribution: 'Open-Meteo',
};

describe('environment autofill helpers', () => {
  it('never clobbers manual edits unless forced', () => {
    expect(mergeConditionText('Calm on shore', true, 'Windy', false)).toBe('Calm on shore');
    expect(mergeConditionText('Calm on shore', true, 'Windy', true)).toBe('Windy');
    expect(mergeConditionText('', false, 'Windy', false)).toBe('Windy');
    expect(mergeConditionText('Keep me', false, undefined, false)).toBe('Keep me');
  });

  it('emits numeric measurement fields and provenance only for present components', () => {
    const fields = conditionMeasurementFields(sample);
    expect(fields.temperatureC).toBe('31.1');
    expect(fields.seaLevelHeightM).toBe('0.86');
    expect(fields.tideState).toBe('Rising tide (flood)');
    expect(fields.precipitationMm).toBe('0.13');
    expect(fields.conditionsSource).toBe('open-meteo');
    const tideOnly = conditionMeasurementFields({ ...sample, weather: null, weatherSummary: '' });
    expect(tideOnly.temperatureC).toBeUndefined();
    expect(tideOnly.seaLevelHeightM).toBe('0.86');
    expect(conditionMeasurementFields(null)).toEqual({});
  });

  it('appends a snippet to observations without duplicates and within the length cap', () => {
    const snippet = formatEnvironmentSnippet(sample);
    expect(snippet).toContain('Tide:');
    expect(snippet).toContain('Weather:');
    const once = appendEnvironmentSnippet('Pneumatophores dense.', snippet, 4000);
    expect(once).toBe(`Pneumatophores dense.\n${snippet}`);
    expect(appendEnvironmentSnippet(once, snippet, 4000)).toBe(once);
    expect(appendEnvironmentSnippet('', snippet, 50)).toHaveLength(50);
    expect(formatEnvironmentSnippet({ ...sample, weather: null, tide: null, weatherSummary: '', tideSummary: '' })).toBe('');
  });
});
