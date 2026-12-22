package metadata

import (
	"encoding/json"
	"testing"
)

func table(t *testing.T, content string) v3Table {
	var table v3Table
	if err := json.Unmarshal([]byte(content), &table); err != nil {
		t.Fatal(err)
	}
	return table
}

func TestMetadata(t *testing.T) {
	t.Run("a named storage becomes its namespace and table", func(t *testing.T) {
		s := storages{namespace: "fallback", named: map[string]v2Storage{
			"old":  {Type: "HBASE", Conf: map[string]any{"namespace": "ab", "tableName": "likes"}},
			"bare": {Type: "HBASE", Conf: map[string]any{"tableName": "likes"}},
			"jdbc": {Type: "JDBC"},
		}}
		for given, then := range map[string]string{
			"old": "ab.likes", "bare": "fallback.likes", "datastore://ab/t": "ab.t", "datastore:///t": "fallback.t",
			"jdbc": "", "missing": "",
		} {
			if got, _ := s.resolve(given); got != then {
				t.Errorf("%s: got %q, want %q", given, got, then)
			}
		}
	})

	t.Run("ts in a v2 index becomes version, and groups are reported", func(t *testing.T) {
		c, lost, err := collection(table(t, `{"table":"likes","mode":"SYNC","schema":{"type":"edge","direction":"BOTH",
			"indexes":[{"index":"recent","fields":[{"field":"ts","order":"DESC"}]}],"groups":[{"group":"daily"}]}}`), "ab.t")
		if err != nil || c.Schema.Indexes[0].Fields[0] != (IndexField{"version", "desc"}) || len(lost) != 1 || lost[0] != "group daily" {
			t.Errorf("got %+v, %v, %v", c, lost, err)
		}
	})

	t.Run("a table marked as a queue becomes a queue with its partitions", func(t *testing.T) {
		q, found := queue(table(t, `{"table":"mails","comment":"queue/v1 {\"numPartitions\":4}","schema":{"type":"immutableEdge"}}`), "ab.t")
		if !found || q.Partitions != 4 || q.Queue != "mails" {
			t.Errorf("got %+v", q)
		}
	})

	t.Run("an omitted default equals the value the server fills in", func(t *testing.T) {
		written := &Collection{Schema: Schema{Type: "edge", Properties: []Property{{Name: "price", Type: "long"}}}}
		var stored Collection
		if err := json.Unmarshal([]byte(`{"database":"","collection":"","mode":"sync","description":"","active":true,
			"schema":{"type":"edge","direction":"both","indexes":[],"properties":[{"name":"price","type":"long","nullable":true,"description":""}]},
			"audit":{"revision":1}}`), &stored); err != nil {
			t.Fatal(err)
		}
		if canonical(written) != canonical(&stored) {
			t.Errorf("%s != %s", canonical(written), canonical(&stored))
		}
	})
}
