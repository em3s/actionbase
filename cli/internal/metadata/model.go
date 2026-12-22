// Package metadata carries definitions from a v3 server to a v4 server.
package metadata

import "strings"

type File struct {
	Databases   []*Database   `yaml:"databases,omitempty"`
	Collections []*Collection `yaml:"collections,omitempty"`
	Queues      []*Queue      `yaml:"queues,omitempty"`
	Aliases     []*Alias      `yaml:"aliases,omitempty"`
}

type Database struct {
	Database    string `yaml:"database" json:"database"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
	Active      *bool  `yaml:"active,omitempty" json:"active,omitempty"`
}

type Collection struct {
	Database    string `yaml:"database" json:"database"`
	Collection  string `yaml:"collection" json:"collection"`
	Schema      Schema `yaml:"schema" json:"schema"`
	Storage     string `yaml:"storage,omitempty" json:"storage,omitempty"`
	Mode        string `yaml:"mode,omitempty" json:"mode,omitempty"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
	Active      *bool  `yaml:"active,omitempty" json:"active,omitempty"`
}

type Schema struct {
	Type       string     `yaml:"type" json:"type"`
	ID         *Field     `yaml:"id,omitempty" json:"id,omitempty"`
	Source     *Field     `yaml:"source,omitempty" json:"source,omitempty"`
	Target     *Field     `yaml:"target,omitempty" json:"target,omitempty"`
	Properties []Property `yaml:"properties,omitempty" json:"properties,omitempty"`
	Direction  string     `yaml:"direction,omitempty" json:"direction,omitempty"`
	Indexes    []Index    `yaml:"indexes,omitempty" json:"indexes,omitempty"`
}

type Field struct {
	Type        string `yaml:"type" json:"type"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
}

type Property struct {
	Name        string `yaml:"name" json:"name"`
	Type        string `yaml:"type" json:"type"`
	Nullable    *bool  `yaml:"nullable,omitempty" json:"nullable,omitempty"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
}

type Index struct {
	Name        string       `yaml:"name" json:"name"`
	Fields      []IndexField `yaml:"fields" json:"fields"`
	Description string       `yaml:"description,omitempty" json:"description,omitempty"`
}

type IndexField struct {
	Name  string `yaml:"name" json:"name"`
	Order string `yaml:"order,omitempty" json:"order,omitempty"`
}

type Queue struct {
	Database    string `yaml:"database" json:"database"`
	Queue       string `yaml:"queue" json:"queue"`
	Partitions  int    `yaml:"partitions,omitempty" json:"partitions,omitempty"`
	Storage     string `yaml:"storage,omitempty" json:"storage,omitempty"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
	Active      *bool  `yaml:"active,omitempty" json:"active,omitempty"`
}

type Alias struct {
	Database    string `yaml:"database" json:"database"`
	Alias       string `yaml:"alias" json:"alias"`
	Collection  string `yaml:"collection" json:"collection"`
	Description string `yaml:"description,omitempty" json:"description,omitempty"`
	Active      *bool  `yaml:"active,omitempty" json:"active,omitempty"`
}

// definition is what import needs to know to find one on the server and compare it.
type definition interface {
	location() (collection, name string)
	blank() definition
	// fill writes out what the server assumes, so that omitted and spelled out values compare equal.
	fill()
}

func (d *Database) location() (string, string) { return "/v4/databases", d.Database }
func (c *Collection) location() (string, string) {
	return "/v4/databases/" + c.Database + "/collections", c.Collection
}
func (q *Queue) location() (string, string) {
	return "/v4/databases/" + q.Database + "/queues", q.Queue
}
func (a *Alias) location() (string, string) {
	return "/v4/databases/" + a.Database + "/aliases", a.Alias
}

func (*Database) blank() definition   { return &Database{} }
func (*Collection) blank() definition { return &Collection{} }
func (*Queue) blank() definition      { return &Queue{} }
func (*Alias) blank() definition      { return &Alias{} }

func (d *Database) fill() { fillTrue(&d.Active) }
func (a *Alias) fill()    { fillTrue(&a.Active) }

func (q *Queue) fill() {
	fillTrue(&q.Active)
	if q.Partitions == 0 {
		q.Partitions = 30
	}
}

func (c *Collection) fill() {
	fillTrue(&c.Active)
	c.Mode = lowerOr(c.Mode, "sync")
	for i := range c.Schema.Properties {
		fillTrue(&c.Schema.Properties[i].Nullable)
	}
	for _, index := range c.Schema.Indexes {
		for i := range index.Fields {
			index.Fields[i].Order = lowerOr(index.Fields[i].Order, "asc")
		}
	}
	switch c.Schema.Type {
	case "edge", "multiEdge":
		c.Schema.Direction = lowerOr(c.Schema.Direction, "both")
	case "immutableEdge":
		c.Schema.Direction = lowerOr(c.Schema.Direction, "out")
	}
}

func fillTrue(value **bool) {
	if *value == nil {
		yes := true
		*value = &yes
	}
}

func lowerOr(value, fallback string) string {
	if value == "" {
		return fallback
	}
	return strings.ToLower(value)
}
