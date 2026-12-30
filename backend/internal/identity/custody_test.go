package identity

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/ed25519"
	"testing"
)

func TestEnvelopeCustodyOpenRoundTrip(t *testing.T) {
	kek := make([]byte, 32)
	for i := range kek {
		kek[i] = byte(i + 7)
	}
	custody, err := NewEnvelopeCustody(kek)
	if err != nil {
		t.Fatalf("new custody: %v", err)
	}
	material, err := custody.Generate()
	if err != nil {
		t.Fatalf("generate: %v", err)
	}
	seed, err := custody.Open(material.WrappedKey, material.Nonce)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	if len(seed) != ed25519.SeedSize {
		t.Fatalf("expected 32-byte seed, got %d", len(seed))
	}
	derived := ed25519.NewKeyFromSeed(seed)
	if !bytes.Equal(derived.Public().(ed25519.PublicKey), material.PublicKey) {
		t.Fatal("unsealed seed does not derive the recorded public key")
	}

	// Tampered ciphertext must fail authentication, never panic or return bytes.
	tampered := append([]byte(nil), material.WrappedKey...)
	tampered[0] ^= 0xff
	if _, err := custody.Open(tampered, material.Nonce); err == nil {
		t.Fatal("tampered wrapped key must not open")
	}

	// Wrong AAD when sealing must not open with the custody AAD.
	block, err := aes.NewCipher(kek)
	if err != nil {
		t.Fatal(err)
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		t.Fatal(err)
	}
	foreign := gcm.Seal(nil, material.Nonce, bytes.Repeat([]byte{0x42}, 32), []byte("wrong/aad"))
	if _, err := custody.Open(foreign, material.Nonce); err == nil {
		t.Fatal("ciphertext sealed under a different AAD must not open")
	}

	// Invalid nonce lengths must fail cleanly.
	for _, badNonce := range [][]byte{nil, {}, make([]byte, 8), make([]byte, 24)} {
		if _, err := custody.Open(material.WrappedKey, badNonce); err == nil {
			t.Fatalf("nonce of length %d must fail", len(badNonce))
		}
	}

	// Truncated ciphertext must fail cleanly.
	if _, err := custody.Open(material.WrappedKey[:4], material.Nonce); err == nil {
		t.Fatal("truncated wrapped key must not open")
	}

	// Nil custody must not panic.
	var nilCustody *EnvelopeCustody
	if _, err := nilCustody.Open(material.WrappedKey, material.Nonce); err == nil {
		t.Fatal("nil custody must return an error")
	}
}
