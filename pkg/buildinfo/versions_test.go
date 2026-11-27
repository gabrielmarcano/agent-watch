package buildinfo

import (
	"bufio"
	"os"
	"regexp"
	"strconv"
	"strings"
	"testing"
)

// VERSIONS at the repo root is the one place component versions are
// written. Every reader (make, build.sh, deploy.sh, Gradle) parses it with
// make's rules, so the file keeps to the subset they all agree on: bare
// KEY=value lines and whole-line comments.
var (
	versionLine = regexp.MustCompile(`^([A-Z][A-Z0-9_]*)=([^\s#"'$\\]+)$`)
	semver      = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$`)
	// CFBundleShortVersionString: three integers, nothing else.
	bundleVersion = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+$`)
)

func readVersions(t *testing.T) map[string]string {
	t.Helper()
	f, err := os.Open("../../VERSIONS")
	if err != nil {
		t.Fatalf("VERSIONS must exist at the repo root: %v", err)
	}
	defer f.Close()
	vs := map[string]string{}
	sc := bufio.NewScanner(f)
	for n := 1; sc.Scan(); n++ {
		line := sc.Text()
		if strings.TrimSpace(line) == "" || strings.HasPrefix(line, "#") {
			continue
		}
		m := versionLine.FindStringSubmatch(line)
		if m == nil {
			t.Errorf("VERSIONS:%d: %q is not a bare KEY=value line (no spaces, quotes or trailing comment)", n, line)
			continue
		}
		if _, dup := vs[m[1]]; dup {
			t.Errorf("VERSIONS:%d: %s is set twice", n, m[1])
		}
		vs[m[1]] = m[2]
	}
	if err := sc.Err(); err != nil {
		t.Fatal(err)
	}
	return vs
}

func TestVersionsFile(t *testing.T) {
	vs := readVersions(t)
	for _, k := range []string{"RELAY_VERSION", "WEAROS_VERSION_NAME", "MOBILE_VERSION_NAME"} {
		if !semver.MatchString(vs[k]) {
			t.Errorf("%s = %q, want x.y.z (optionally -suffix)", k, vs[k])
		}
	}
	// BRIDGE_VERSION also stamps Agent Watch Bridge.app's CFBundleShortVersionString.
	if !bundleVersion.MatchString(vs["BRIDGE_VERSION"]) {
		t.Errorf("BRIDGE_VERSION = %q, want x.y.z (a macOS bundle version)", vs["BRIDGE_VERSION"])
	}
	for _, k := range []string{"WEAROS_VERSION_CODE", "MOBILE_VERSION_CODE"} {
		code, err := strconv.Atoi(vs[k])
		if err != nil || code < 1 || code > 2100000000 {
			t.Errorf("%s = %q, want an integer from 1 to 2100000000", k, vs[k])
		}
	}
}
