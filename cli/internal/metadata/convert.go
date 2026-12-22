package metadata

import (
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"strings"
)

type v3Database struct {
	Database, Comment string
	Active            bool
}

type v3Alias struct {
	Database, Alias, Table, Comment string
	Active                          bool
}

type v3Table struct {
	Database, Table, Mode, Storage, Comment string
	Active                                  bool
	Schema                                  struct {
		Type, Direction    string
		ID, Source, Target *v3Field
		Properties         []struct {
			Name, Type, Comment string
			Nullable            bool
		}
		Indexes []struct {
			Index, Comment string
			Fields         []struct{ Field, Order string }
		}
		Groups []struct{ Group string }
		Caches []struct{ Cache string }
	}
}

type v3Field struct{ Type, Comment string }

type v2Storage struct {
	Name, Type string
	Conf       map[string]any
}

const queueMarker = "queue/v1 "

var (
	namePattern  = regexp.MustCompile(`^[a-z][a-z0-9_]{0,63}$`)
	tablePattern = regexp.MustCompile(`^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$`)
)

// storages turns what a v3 table calls its storage into the v4 "namespace.table".
type storages struct {
	namespace string
	named     map[string]v2Storage
}

func (s storages) resolve(storage string) (string, error) {
	namespace, table := "", ""
	if uri, found := strings.CutPrefix(storage, "datastore://"); found {
		namespace, table, _ = strings.Cut(uri, "/")
	} else if named, found := s.named[storage]; !found {
		return "", fmt.Errorf("storage %q is not on the server", storage)
	} else if named.Type != "HBASE" {
		return "", fmt.Errorf("storage %q is %s, not HBase", storage, named.Type)
	} else {
		namespace, table = conf(named, "namespace", "hbaseNamespace"), conf(named, "tableName", "hbaseTable")
	}
	if namespace == "" {
		namespace = s.namespace
	}
	if namespace == "" {
		return "", fmt.Errorf("storage %q names no namespace, pass --namespace", storage)
	}
	if resolved := namespace + "." + table; tablePattern.MatchString(resolved) {
		return resolved, nil
	}
	return "", fmt.Errorf("storage %q is table %q of namespace %q, which v4 does not accept", storage, table, namespace)
}

func conf(storage v2Storage, keys ...string) string {
	for _, key := range keys {
		if value, _ := storage.Conf[key].(string); value != "" {
			return value
		}
	}
	return ""
}

// queue reads a table that backs a v3 queue, which its comment marks.
func queue(t v3Table, storage string) (*Queue, bool) {
	encoded, found := strings.CutPrefix(t.Comment, queueMarker)
	var meta struct{ NumPartitions int }
	if !found || t.Schema.Type != "immutableEdge" || json.Unmarshal([]byte(encoded), &meta) != nil {
		return nil, false
	}
	return &Queue{Database: t.Database, Queue: t.Table, Partitions: meta.NumPartitions, Storage: storage, Active: &t.Active}, true
}

// collection also returns what v4 has no place for. An error means the table cannot be carried over at all.
func collection(t v3Table, storage string) (*Collection, []string, error) {
	var lost []string
	for _, group := range t.Schema.Groups {
		lost = append(lost, "group "+group.Group)
	}
	for _, cache := range t.Schema.Caches {
		lost = append(lost, "cache "+cache.Cache)
	}
	mode := strings.ToLower(t.Mode)
	if mode != "sync" && mode != "async" {
		lost = append(lost, "mode "+t.Mode+" (registered as sync)")
		mode = "sync"
	}
	schema := Schema{
		Type:      t.Schema.Type,
		ID:        field(t.Schema.ID),
		Source:    field(t.Schema.Source),
		Target:    field(t.Schema.Target),
		Direction: strings.ToLower(t.Schema.Direction),
	}
	known := map[string]bool{"version": true, "source": true, "target": true}
	if schema.Type == "multiEdge" {
		known["_source"], known["_target"] = true, true
	}
	for _, p := range t.Schema.Properties {
		nullable := p.Nullable
		schema.Properties = append(schema.Properties, Property{p.Name, p.Type, &nullable, p.Comment})
		known[p.Name] = true
	}
	// v2 indexes may use v2 names for the fields every edge has.
	renamed := map[string]string{"ts": "version", "src": "source", "tgt": "target"}
	var unknown []error
	for _, i := range t.Schema.Indexes {
		index := Index{Name: i.Index, Description: i.Comment}
		for _, f := range i.Fields {
			name := f.Field
			if !known[name] && renamed[name] != "" {
				name = renamed[name]
			}
			if !known[name] {
				unknown = append(unknown, fmt.Errorf("index %s uses %q, which is not a property", i.Index, f.Field))
			}
			index.Fields = append(index.Fields, IndexField{name, strings.ToLower(f.Order)})
		}
		schema.Indexes = append(schema.Indexes, index)
	}
	if len(unknown) > 0 {
		return nil, lost, errors.Join(unknown...)
	}
	return &Collection{t.Database, t.Table, schema, storage, mode, t.Comment, &t.Active}, lost, nil
}

func field(f *v3Field) *Field {
	if f == nil {
		return nil
	}
	return &Field{f.Type, f.Comment}
}
