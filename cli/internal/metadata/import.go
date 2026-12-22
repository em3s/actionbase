package metadata

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"

	"gopkg.in/yaml.v3"

	"github.com/kakao/actionbase/internal/api"
)

type outcome string

const (
	created  outcome = "created"
	pending  outcome = "would create"
	same     outcome = "same"
	conflict outcome = "conflict"
	failed   outcome = "failed"
)

// Import creates what the server lacks and never overwrites, so it is safe to run again.
func Import(client api.Client, path string, dryRun bool, out io.Writer) error {
	definitions, err := read(path)
	if err != nil {
		return err
	}
	if _, err := client.Call(http.MethodGet, "/v4/databases", nil); err != nil {
		return fmt.Errorf("not a reachable v4 server: %w", err)
	}
	counts := map[outcome]int{}
	for _, d := range definitions {
		result, detail := apply(client, d, dryRun)
		counts[result]++
		collection, name := d.location()
		fmt.Fprintf(out, "%-12s %s/%s %s\n", result, collection, name, detail)
	}
	fmt.Fprintf(out, "created %d, would create %d, same %d, conflict %d, failed %d\n",
		counts[created], counts[pending], counts[same], counts[conflict], counts[failed])
	if counts[conflict]+counts[failed] > 0 {
		return errors.New("import is incomplete")
	}
	return nil
}

// read keeps the order in which the server can accept definitions.
func read(path string) ([]definition, error) {
	content, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var file File
	decoder := yaml.NewDecoder(bytes.NewReader(content))
	decoder.KnownFields(true)
	if err := decoder.Decode(&file); err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	var all []definition
	for _, d := range file.Databases {
		all = append(all, d)
	}
	for _, c := range file.Collections {
		all = append(all, c)
	}
	for _, q := range file.Queues {
		all = append(all, q)
	}
	for _, a := range file.Aliases {
		all = append(all, a)
	}
	return all, nil
}

func apply(client api.Client, desired definition, dryRun bool) (outcome, string) {
	collection, name := desired.location()
	existing := desired.blank()
	err := client.Get(collection+"/"+name, existing)
	var failure *api.Error
	switch {
	case err == nil:
		if wanted, found := canonical(desired), canonical(existing); wanted != found {
			return conflict, fmt.Sprintf("\n  server: %s\n  file:   %s", found, wanted)
		}
		return same, ""
	case !errors.As(err, &failure) || failure.Status != http.StatusNotFound:
		return failed, err.Error()
	case dryRun:
		return pending, ""
	}
	body, err := json.Marshal(desired)
	if err == nil {
		_, err = client.Call(http.MethodPost, collection, body)
	}
	if err != nil {
		return failed, err.Error()
	}
	return created, ""
}

func canonical(d definition) string {
	d.fill()
	encoded, _ := json.Marshal(d)
	return string(encoded)
}
