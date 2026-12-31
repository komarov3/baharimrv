package geo

import (
	"fmt"
	"math"
	"strconv"
	"strings"
)

// Coordinate flag levels and provenance labels are part of the API contract mirrored
// by Android's PlotCoordinateFlag.kt. Change both sides and their parity tables together.
const (
	CoordinateFlagOK      = "ok"
	CoordinateFlagCaution = "caution"
	CoordinateFlagWarning = "warning"

	ContainmentInside  = "inside"
	ContainmentOutside = "outside"
	ContainmentUnknown = "unknown"

	BasisSurveyedBoundary = "surveyed_boundary"
	BasisEstimatedCell    = "estimated_cell"
	BasisNone             = "none"
)

const (
	lowAccuracyWarningMetres = 100.0
	goodGPSAccuracyMetres    = 30.0
	minCellSideMetres        = 30.0
)

// PlotReference is the geometry a capture coordinate is checked against. Ring is
// only populated for BasisSurveyedBoundary (a validated GeoJSON outer ring) or
// BasisEstimatedCell (a square fallback around the plot pin); it is nil for BasisNone.
type PlotReference struct {
	Ring  Ring
	Basis string
}

// CoordinateFlag is a read-only diagnostic. It never mutates or blocks a record.
type CoordinateFlag struct {
	Level                 string   `json:"coordinateFlagLevel"`
	Containment           string   `json:"plotContainment"`
	ContainmentBasis      string   `json:"plotContainmentBasis"`
	DistanceOutsideMeters *float64 `json:"distanceOutsideMeters"`
	Label                 string   `json:"coordinateFlagLabel"`
}

// BuildPlotReference prefers a valid surveyed polygon and otherwise falls back to an
// estimated square cell only when both a valid centroid and a positive area exist.
func BuildPlotReference(boundary []byte, centroidLat, centroidLon float64, areaHectares string) PlotReference {
	if len(boundary) > 0 {
		if ring, err := ParsePolygon(boundary); err == nil {
			return PlotReference{Ring: ring, Basis: BasisSurveyedBoundary}
		}
	}
	area, err := strconv.ParseFloat(strings.TrimSpace(areaHectares), 64)
	if err == nil && area > 0 && !math.IsNaN(area) && !math.IsInf(area, 0) &&
		centroidLat >= -90 && centroidLat <= 90 && centroidLon >= -180 && centroidLon <= 180 {
		return PlotReference{Ring: CellRing(centroidLat, centroidLon, area), Basis: BasisEstimatedCell}
	}
	return PlotReference{Ring: nil, Basis: BasisNone}
}

// CellRing builds the square fallback outline (side sqrt(areaHectares*10000) metres,
// floored at 30 m) used by satellite analysis cells. Coordinates are [lon, lat].
func CellRing(lat, lon, areaHectares float64) Ring {
	side := math.Sqrt(math.Max(areaHectares, 0) * 10_000)
	if side < minCellSideMetres {
		side = minCellSideMetres
	}
	dlat := side / 2 / MetresPerDegreeLat
	cosLat := math.Cos(lat * math.Pi / 180)
	if cosLat == 0 {
		cosLat = 1
	}
	dlon := side / 2 / (MetresPerDegreeLat * cosLat)
	west, east := lon-dlon, lon+dlon
	south, north := lat-dlat, lat+dlat
	return Ring{{west, south}, {east, south}, {east, north}, {west, north}, {west, south}}
}

// DistanceOutsideRingMetres returns 0 inside the ring and otherwise the shortest
// distance in metres from the point to any ring edge in the local equirectangular frame.
func DistanceOutsideRingMetres(ring Ring, lat, lon float64) float64 {
	if PointInRing(ring, lat, lon) {
		return 0
	}
	x, y := projectAround(ring, lat, lon)
	minDist := math.Inf(1)
	for i := 1; i < len(x); i++ {
		dx := x[i] - x[i-1]
		dy := y[i] - y[i-1]
		lenSq := dx*dx + dy*dy
		t := 0.0
		if lenSq > 0 {
			t = -(x[i-1]*dx + y[i-1]*dy) / lenSq
			if t < 0 {
				t = 0
			} else if t > 1 {
				t = 1
			}
		}
		px := x[i-1] + t*dx
		py := y[i-1] + t*dy
		if d := math.Hypot(px, py); d < minDist {
			minDist = d
		}
	}
	if math.IsInf(minDist, 1) {
		return 0
	}
	return minDist
}

// EvaluateCoordinateFlag checks recorded coordinates against a plot reference.
// Green ("ok") is reserved for satellite GPS inside a surveyed boundary with good
// reported accuracy; manual, network, unrecorded or estimated-cell results never get
// "ok". Coordinates are read-only inputs and are never modified.
func EvaluateCoordinateFlag(ref PlotReference, lat, lon, accuracyMeters float64, coordinateSource string) CoordinateFlag {
	basis := ref.Basis
	if basis != BasisSurveyedBoundary && basis != BasisEstimatedCell {
		basis = BasisNone
	}
	if basis != BasisNone && len(ref.Ring) < 4 {
		basis = BasisNone
	}

	source := normalizeFlagSource(coordinateSource)
	accuracyKnown := accuracyMeters > 0 && !math.IsNaN(accuracyMeters) && !math.IsInf(accuracyMeters, 0)
	locationPart := locationSourcePart(source, accuracyMeters, accuracyKnown)

	coordsValid := lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180
	if !coordsValid {
		return CoordinateFlag{
			Level:            CoordinateFlagWarning,
			Containment:      ContainmentUnknown,
			ContainmentBasis: basis,
			Label:            "Coordinates unrecorded or invalid — cannot check plot containment",
		}
	}

	containment := ContainmentUnknown
	var distanceOutsideMeters *float64
	var distanceOutside float64
	if basis != BasisNone {
		if PointInRing(ref.Ring, lat, lon) {
			containment = ContainmentInside
			zero := 0.0
			distanceOutsideMeters = &zero
		} else {
			containment = ContainmentOutside
			distanceOutside = DistanceOutsideRingMetres(ref.Ring, lat, lon)
			rounded := math.Round(distanceOutside)
			distanceOutsideMeters = &rounded
		}
	}

	level := CoordinateFlagOK
	switch {
	case (containment == ContainmentOutside && basis == BasisSurveyedBoundary) || (accuracyKnown && accuracyMeters > lowAccuracyWarningMetres):
		level = CoordinateFlagWarning
	case containment != ContainmentInside || basis != BasisSurveyedBoundary || source != "gps" || !accuracyKnown || accuracyMeters > goodGPSAccuracyMetres:
		level = CoordinateFlagCaution
	}

	var containmentPart string
	switch basis {
	case BasisSurveyedBoundary:
		if containment == ContainmentInside {
			containmentPart = "Inside surveyed plot boundary"
		} else {
			containmentPart = formatOutsideDistance(distanceOutside) + " outside surveyed plot boundary"
		}
	case BasisEstimatedCell:
		if containment == ContainmentInside {
			containmentPart = "Inside estimated plot cell (no surveyed boundary)"
		} else {
			containmentPart = formatOutsideDistance(distanceOutside) + " outside estimated plot cell (no surveyed boundary)"
		}
	default:
		containmentPart = "Plot containment unknown (no boundary or pin)"
	}

	return CoordinateFlag{
		Level:                 level,
		Containment:           containment,
		ContainmentBasis:      basis,
		DistanceOutsideMeters: distanceOutsideMeters,
		Label:                 containmentPart + " · " + locationPart,
	}
}

// MockLocationLabel prefixes a flag whose capture the device reported as mocked.
const MockLocationLabel = "Device reported a mock location"

// ApplyMockLocation escalates a coordinate flag for a device-reported mock fix. It can only make a
// record look worse: "ok" and "caution" become "warning", and a warning keeps its own reason with the
// mock notice in front of it. Mirrored by Android's withMockLocationFinding in PlotCoordinateFlag.kt —
// change both sides and the parity table together.
func ApplyMockLocation(flag CoordinateFlag) CoordinateFlag {
	if flag.Level != CoordinateFlagWarning {
		flag.Level = CoordinateFlagWarning
	}
	if !strings.HasPrefix(flag.Label, MockLocationLabel) {
		flag.Label = MockLocationLabel + " · " + flag.Label
	}
	return flag
}

func normalizeFlagSource(source string) string {
	switch strings.TrimSpace(strings.ToLower(source)) {
	case "gps":
		return "gps"
	case "network":
		return "network"
	case "manual":
		return "manual"
	default:
		return "unrecorded"
	}
}

func locationSourcePart(source string, accuracyMeters float64, accuracyKnown bool) string {
	switch source {
	case "gps":
		if accuracyKnown {
			return fmt.Sprintf("GPS ±%.0f m", accuracyMeters)
		}
		return "GPS accuracy unrecorded"
	case "network":
		if accuracyKnown {
			return fmt.Sprintf("Network location ±%.0f m (not satellite GPS)", accuracyMeters)
		}
		return "Network location (accuracy unrecorded, not satellite GPS)"
	case "manual":
		if accuracyKnown {
			return fmt.Sprintf("Manual coordinates (unverified, reported ±%.0f m)", accuracyMeters)
		}
		return "Manual coordinates (unverified)"
	default:
		return "Location source unrecorded"
	}
}

func formatOutsideDistance(d float64) string {
	if d < 1 {
		return "<1 m"
	}
	return fmt.Sprintf("~%.0f m", math.Round(d))
}
