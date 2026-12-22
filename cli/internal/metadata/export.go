package metadata

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"sort"
	"strings"

	"gopkg.in/yaml.v3"

	"github.com/kakao/actionbase/internal/api"
)

type export struct {
	client   api.Client
	storages storages
	file     File
	report   []string
}

// Export reads a v3 server, writes v4 definitions to out and what v4 cannot hold to problems.
func Export(client api.Client, namespace string, out, problems io.Writer) error {
	e := &export{client: client, storages: storages{namespace: namespace}}
	if err := errors.Join(e.readStorages(), e.readDatabases(), e.readPrepared()); err != nil {
		return err
	}
	encoder := yaml.NewEncoder(out)
	encoder.SetIndent(2)
	if err := errors.Join(encoder.Encode(e.file), encoder.Close()); err != nil {
		return err
	}
	if len(e.report) > 0 {
		fmt.Fprintf(problems, "Not carried over to v4 (%d):\n- %s\n", len(e.report), strings.Join(e.report, "\n- "))
	}
	return nil
}

func (e *export) lose(format string, args ...any) {
	e.report = append(e.report, fmt.Sprintf(format, args...))
}

func (e *export) named(kind string, names ...string) bool {
	if namePattern.MatchString(names[len(names)-1]) {
		return true
	}
	e.lose("%s %s: v4 does not accept the name", kind, strings.Join(names, "."))
	return false
}

func (e *export) readStorages() error {
	var page struct{ Content []v2Storage }
	if err := optional(e.client.Get("/graph/v2/storage", &page)); err != nil {
		return err
	}
	e.storages.named = map[string]v2Storage{}
	for _, storage := range page.Content {
		e.storages.named[storage.Name] = storage
	}
	return nil
}

func (e *export) readDatabases() error {
	databases, err := list(e.client, "/graph/v3/databases?status=ALL", func(d v3Database) string { return d.Database })
	if err != nil {
		return err
	}
	for _, d := range databases {
		if d.Database == "sys" {
			continue
		}
		if !e.named("database", d.Database) {
			e.lose("everything in database %s", d.Database)
			continue
		}
		active := d.Active
		e.file.Databases = append(e.file.Databases, &Database{d.Database, d.Comment, &active})
		if err := e.readTables(d.Database); err != nil {
			return err
		}
	}
	return nil
}

func (e *export) readTables(database string) error {
	path := "/graph/v3/databases/" + database
	tables, err := list(e.client, path+"/tables?status=ALL", func(t v3Table) string { return t.Table })
	if err != nil {
		return err
	}
	kept := map[string]bool{}
	for _, t := range tables {
		t.Database = database
		kept[t.Table] = e.addTable(t)
	}
	aliases, err := list(e.client, path+"/aliases?status=ALL", func(a v3Alias) string { return a.Alias })
	if err != nil {
		return err
	}
	for _, a := range aliases {
		switch active := a.Active; {
		case !e.named("alias", database, a.Alias):
		case !kept[a.Table]:
			e.lose("alias %s.%s: its table %s is not carried over", database, a.Alias, a.Table)
		default:
			e.file.Aliases = append(e.file.Aliases, &Alias{database, a.Alias, a.Table, a.Comment, &active})
		}
	}
	return nil
}

// addTable reports whether the table became a collection, which is what an alias can point to.
func (e *export) addTable(t v3Table) bool {
	name := t.Database + "." + t.Table
	if !e.named("table", t.Database, t.Table) {
		return false
	}
	storage, err := e.storages.resolve(t.Storage)
	if err != nil {
		e.lose("table %s: %v", name, err)
		return false
	}
	if q, found := queue(t, storage); found {
		e.file.Queues = append(e.file.Queues, q)
		return false
	}
	c, lost, err := collection(t, storage)
	for _, item := range lost {
		e.lose("table %s: %s", name, item)
	}
	if err != nil {
		e.lose("table %s: %v", name, strings.ReplaceAll(err.Error(), "\n", "; "))
		return false
	}
	e.file.Collections = append(e.file.Collections, c)
	return true
}

func (e *export) readPrepared() error {
	for _, prepared := range []struct{ kind, path string }{{"prepared query", ""}, {"prepared query alias", "/aliases"}} {
		var found json.RawMessage
		if err := optional(e.client.Get("/graph/v3/prepared-queries"+prepared.path, &found)); err != nil {
			return err
		}
		var page struct{ Content []map[string]any }
		if json.Unmarshal(found, &page.Content) != nil {
			_ = json.Unmarshal(found, &page)
		}
		for _, item := range page.Content {
			name := item["alias"]
			if name == nil {
				name = item["id"]
			}
			e.lose("%s %v", prepared.kind, name)
		}
	}
	return nil
}

func list[T any](client api.Client, path string, name func(T) string) ([]T, error) {
	var items []T
	err := client.Get(path, &items)
	sort.Slice(items, func(i, j int) bool { return name(items[i]) < name(items[j]) })
	return items, err
}

// optional lets a server that lacks an endpoint pass, as older and newer v3 releases differ.
func optional(err error) error {
	var failure *api.Error
	if errors.As(err, &failure) && failure.Status == http.StatusNotFound {
		return nil
	}
	return err
}
