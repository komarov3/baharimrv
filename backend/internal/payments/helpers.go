package payments

import (
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"regexp"
	"strings"

	"github.com/shopspring/decimal"
)

type providerError struct {
	kind    string // "invalid", "unavailable", "transport"
	message string
}

func (e *providerError) Error() string { return e.message }
func (e *providerError) Unwrap() error {
	switch e.kind {
	case "transport":
		return ErrTransport
	default:
		return nil
	}
}

func invalidError(format string, args ...any) error {
	return &providerError{kind: "invalid", message: fmt.Sprintf(format, args...)}
}

func unavailableError(message string) error {
	return &providerError{kind: "unavailable", message: message}
}

func transportError(format string, args ...any) error {
	return &providerError{kind: "transport", message: fmt.Sprintf(format, args...)}
}

// IsTransport reports whether an error came from a timeout, network failure or
// provider 5xx, where a payout may still have been accepted by the provider.
func IsTransport(err error) bool {
	return errors.Is(err, ErrTransport)
}

type TextString string

func (t *TextString) UnmarshalJSON(data []byte) error {
	s := strings.TrimSpace(string(data))
	if s == "" || s == "null" {
		*t = ""
		return nil
	}
	if s[0] == '"' {
		var v string
		if err := json.Unmarshal(data, &v); err != nil {
			return err
		}
		*t = TextString(v)
		return nil
	}
	*t = TextString(s)
	return nil
}

var kenyaPhonePattern = regexp.MustCompile(`^254[17]\d{8}$`)

// NormalizeKenyanPhone converts 07XXXXXXXX, 7XXXXXXXX, 2547XXXXXXXX or
// +2547XXXXXXXX (and 01XX equivalents) to Daraja's 2547XXXXXXXX form.
func NormalizeKenyanPhone(raw string) (string, error) {
	clean := strings.TrimSpace(raw)
	clean = strings.ReplaceAll(clean, " ", "")
	clean = strings.ReplaceAll(clean, "-", "")
	clean = strings.ReplaceAll(clean, "(", "")
	clean = strings.ReplaceAll(clean, ")", "")
	clean = strings.TrimPrefix(clean, "+")
	switch {
	case strings.HasPrefix(clean, "254"):
	case strings.HasPrefix(clean, "0") && len(clean) == 10:
		clean = "254" + clean[1:]
	case len(clean) == 9:
		clean = "254" + clean
	}
	if !kenyaPhonePattern.MatchString(clean) {
		return "", fmt.Errorf("enter a valid Kenyan mobile number such as 0712345678 or +254712345678")
	}
	return clean, nil
}

var zeroDecimalCurrencies = map[string]bool{
	"BIF": true, "CLP": true, "DJF": true, "GNF": true, "JPY": true, "KMF": true,
	"KRW": true, "MGA": true, "PYG": true, "RWF": true, "UGX": true, "VND": true,
	"VUV": true, "XAF": true, "XOF": true, "XPF": true,
}

// MinorUnits converts a decimal major-unit amount into integer Stripe minor units
// without floating-point rounding. Zero-decimal currencies multiply by 1.
func MinorUnits(amount, currency string) (int64, error) {
	d, err := decimal.NewFromString(strings.TrimSpace(amount))
	if err != nil || !d.IsPositive() {
		return 0, invalidError("amount must be a positive decimal number")
	}
	mult := decimal.NewFromInt(100)
	if zeroDecimalCurrencies[strings.ToUpper(currency)] {
		mult = decimal.NewFromInt(1)
	}
	scaled := d.Mul(mult)
	if !scaled.IsInteger() {
		return 0, invalidError("amount has more decimal places than %s supports for card payments", currency)
	}
	if scaled.GreaterThan(decimal.NewFromInt(math.MaxInt64)) {
		return 0, invalidError("amount is too large")
	}
	return scaled.IntPart(), nil
}

// wholePositiveInteger validates integer currency units required by Daraja STK
// and B2C Amount fields.
func wholePositiveInteger(amount, currency string) (string, error) {
	d, err := decimal.NewFromString(strings.TrimSpace(amount))
	if err != nil || !d.IsPositive() || !d.Equal(d.Round(0)) {
		return "", invalidError("M-Pesa amounts must be a positive whole number of %s (no cents)", currency)
	}
	if d.GreaterThan(decimal.NewFromInt(10_000_000)) {
		return "", invalidError("M-Pesa amount exceeds the maximum supported per transaction")
	}
	return d.Round(0).StringFixed(0), nil
}

func jsonScalarString(v any) string {
	switch t := v.(type) {
	case string:
		return t
	case json.Number:
		return t.String()
	default:
		return ""
	}
}

func KindOf(err error) string {
	var pe *providerError
	if errors.As(err, &pe) {
		return pe.kind
	}
	if errors.Is(err, ErrTransport) {
		return "transport"
	}
	return ""
}

// WholeAmount validates a positive whole-unit amount for M-Pesa Daraja.
func WholeAmount(amount, currency string) (string, error) {
	return wholePositiveInteger(amount, currency)
}
