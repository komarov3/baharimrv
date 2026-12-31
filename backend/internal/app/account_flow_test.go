package app_test

import (
	"net/http"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/models"
)

// TestAccountExportThenClosureThroughTheRealRouter drives the two endpoints the way a
// client does, which is the only place the parts that matter meet: the bearer middleware
// that has to reject a revoked session, the audit middleware that writes after the
// handler, and the gin route table. The handler-level tests in internal/api cannot see
// any of that.
func TestAccountExportThenClosureThroughTheRealRouter(t *testing.T) {
	f := newFixture(t)
	owner := f.register(models.RoleManager, "erasure")

	project := f.must(http.MethodPost, "/api/v1/projects", owner.token, map[string]any{
		"name": "Closing Soon", "methodologyId": f.methodologyID,
		"communityGroup": "Test community group", "species": "Rhizophora mucronata",
		"communityShareBasisPoints": 6000, "sites": []string{"Mikoko Park"},
		"plots": []map[string]any{{
			"code": "CLOSE-P1", "siteName": "Mikoko Park", "latitude": -4.0532,
			"longitude": 39.6741, "areaHectares": "1.000000",
		}},
	}, http.StatusCreated)
	projectID := project.str("id")

	export := f.must(http.MethodGet, "/api/v1/users/me/export", owner.token, nil, http.StatusOK)
	if export.str("schema") != "baharimrv-account-export/1" {
		t.Fatalf("export schema = %q", export.str("schema"))
	}
	if export.str("account", "email") != owner.email {
		t.Fatalf("export described the wrong subject: %q", export.str("account", "email"))
	}
	if len(export.list("projects")) != 1 {
		t.Fatalf("expected the one project, got %v", export.list("projects"))
	}
	if failed, ok := export.body["failedSections"]; ok {
		t.Fatalf("a section failed: %v", failed)
	}
	body := string(export.raw)
	for _, key := range []string{"passwordHash", "tokenHash", "wrappedKey", "storageUri", "codeHash"} {
		if strings.Contains(body, `"`+key+`"`) {
			t.Fatalf("export serialised %s", key)
		}
	}

	// Closure asks for the password, then refuses while the work is still live.
	f.must(http.MethodPost, "/api/v1/users/me/close", owner.token,
		map[string]any{"password": "not-the-account-password"}, http.StatusForbidden)
	blocked := f.must(http.MethodPost, "/api/v1/users/me/close", owner.token,
		map[string]any{"password": testPassword}, http.StatusConflict)
	if blocked.str("error", "code") != "closure_blocked" {
		t.Fatalf("expected closure_blocked, got %s", blocked.raw)
	}

	f.must(http.MethodPost, "/api/v1/projects/"+projectID+"/archive", owner.token, nil, http.StatusOK)
	closed := f.must(http.MethodPost, "/api/v1/users/me/close", owner.token,
		map[string]any{"password": testPassword}, http.StatusOK)
	if closed.str("status") != "closed" {
		t.Fatalf("closure response: %s", closed.raw)
	}
	if closed.body["revoked"] == nil || closed.body["preserved"] == nil {
		t.Fatalf("closure reported no counts: %s", closed.raw)
	}

	// The token that made the call is dead, and re-authentication cannot resurrect it.
	f.must(http.MethodGet, "/api/v1/users/me/export", owner.token, nil, http.StatusUnauthorized)
	f.must(http.MethodPost, "/api/v1/auth/login", "", map[string]any{
		"email": owner.email, "password": testPassword,
	}, http.StatusUnauthorized)

	var user models.User
	if err := f.app.DB.First(&user, "id = ?", owner.id).Error; err != nil {
		t.Fatalf("read back the closed account: %v", err)
	}
	if user.Status != models.UserStatusClosed || user.ClosedAt == nil {
		t.Fatalf("closure not recorded on the row: %+v", user)
	}
	if user.Email == owner.email || user.DisplayName == "erasure" {
		t.Fatalf("identity fields survived erasure: %+v", user)
	}
	var live int64
	if err := f.app.DB.Model(&models.LocalSession{}).
		Where("user_id = ? AND revoked_at IS NULL", owner.id).Count(&live).Error; err != nil {
		t.Fatalf("count sessions: %v", err)
	}
	if live != 0 {
		t.Fatalf("%d sessions still unrevoked after closure", live)
	}
	// The project the account created is still there for whoever audits its claims.
	var preserved models.ConservationProject
	if err := f.app.DB.First(&preserved, "id = ?", projectID).Error; err != nil {
		t.Fatalf("closure destroyed an anchored project: %v", err)
	}
	if preserved.ManagerID != owner.id {
		t.Fatalf("content linkage was rewritten rather than left alone: %q", preserved.ManagerID)
	}
	// The closure request is audited, and the audit middleware survives it: the row keeps
	// the fact of the erasure while the handler wipes the address it came from.
	var audit models.AuditEvent
	if err := f.app.DB.Where("action = ? AND resource = ?", "api_write", "/api/v1/users/me/close").
		Order("created_at desc").First(&audit).Error; err != nil {
		t.Fatalf("read the closure audit row: %v", err)
	}
	if audit.UserID != owner.id {
		t.Fatalf("closure audit attributed to %q", audit.UserID)
	}
	if audit.IPAddress != "" {
		t.Fatalf("closure audit kept the address of an erased account: %q", audit.IPAddress)
	}
}

// TestDisabledAccountCannotKeepUsingItsSession is the admin counterpart: suspension has
// to end access now, and re-enabling must not restore it.
func TestDisabledAccountCannotKeepUsingItsSession(t *testing.T) {
	f := newFixture(t)
	admin := f.registerAdmin("suspend-admin")
	target := f.register(models.RoleManager, "suspended")

	f.must(http.MethodGet, "/api/v1/projects", target.token, nil, http.StatusOK)
	f.must(http.MethodPost, "/api/v1/admin/users/"+target.id+"/disable", admin.token,
		map[string]any{"password": testPassword}, http.StatusOK)
	f.must(http.MethodGet, "/api/v1/projects", target.token, nil, http.StatusUnauthorized)
	f.must(http.MethodPost, "/api/v1/admin/users/"+admin.id+"/disable", admin.token,
		map[string]any{"password": testPassword}, http.StatusConflict)
	f.must(http.MethodPost, "/api/v1/admin/users/"+"00000000-0000-4000-8000-000000000000"+"/disable",
		admin.token, map[string]any{"password": testPassword}, http.StatusNotFound)

	f.must(http.MethodPost, "/api/v1/admin/users/"+target.id+"/enable", admin.token,
		map[string]any{"password": testPassword}, http.StatusOK)
	// Re-enabled, but the pre-suspension session stays dead: getting back in takes the password.
	f.must(http.MethodGet, "/api/v1/projects", target.token, nil, http.StatusUnauthorized)
	relogin := f.must(http.MethodPost, "/api/v1/auth/login", "", map[string]any{
		"email": target.email, "password": testPassword,
	}, http.StatusOK)
	f.must(http.MethodGet, "/api/v1/projects", relogin.str("sessionToken"), nil, http.StatusOK)
}
