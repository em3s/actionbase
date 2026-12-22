// Package load sends the requests listed in a yaml file.
package load

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"strconv"
	"strings"
	"time"

	"gopkg.in/yaml.v3"

	"github.com/kakao/actionbase/internal/api"
)

const now = "__CURRENT_TIMESTAMP__"

type request struct {
	Method string `yaml:"method"`
	Path   string `yaml:"path"`
	Body   any    `yaml:"body"`
}

// File stops at the first failure. Creating what already exists is not one, so a file can be loaded again.
func File(client api.Client, path string, out io.Writer) error {
	content, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	var requests []request
	text := strings.ReplaceAll(string(content), now, strconv.FormatInt(time.Now().UnixMilli(), 10))
	if err := yaml.Unmarshal([]byte(text), &requests); err != nil {
		return fmt.Errorf("%s: %w", path, err)
	}
	for _, r := range requests {
		if err := r.send(client, out); err != nil {
			return err
		}
	}
	return nil
}

func (r request) send(client api.Client, out io.Writer) error {
	if r.Method == "" {
		r.Method = http.MethodPost
	}
	body, err := json.Marshal(r.Body)
	if err != nil {
		return err
	}
	response, err := client.Call(r.Method, r.Path, body)
	var failure *api.Error
	if errors.As(err, &failure) && failure.Status == http.StatusConflict && strings.HasSuffix(failure.Message, "already exists") {
		fmt.Fprintf(out, "exists %s: %s\n", r.Path, failure.Message)
		return nil
	}
	if err != nil {
		return err
	}
	var written struct {
		Results []struct{ Status, Error string }
	}
	if json.Unmarshal(response, &written) == nil {
		for _, result := range written.Results {
			if result.Status == "error" {
				return fmt.Errorf("%s %s: %s", r.Method, r.Path, result.Error)
			}
		}
	}
	fmt.Fprintf(out, "ok     %s %s\n", r.Method, r.Path)
	return nil
}
