// Package api calls an Actionbase server over HTTP.
package api

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

type Client struct {
	Host string
	Key  string
}

type Error struct {
	Request string
	Status  int
	Message string
}

func (e *Error) Error() string {
	return fmt.Sprintf("%s: %d %s", e.Request, e.Status, e.Message)
}

var transport = &http.Client{Timeout: 30 * time.Second}

// Call returns the response body, or an *Error when the status is not 2xx.
func (c Client) Call(method, path string, body []byte) ([]byte, error) {
	request, err := http.NewRequest(method, c.Host+path, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	request.Header.Set("Content-Type", "application/json")
	if c.Key != "" {
		request.Header.Set("Authorization", c.Key)
	}
	response, err := transport.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	content, err := io.ReadAll(response.Body)
	if err != nil {
		return nil, err
	}
	if response.StatusCode >= http.StatusMultipleChoices {
		return nil, &Error{method + " " + path, response.StatusCode, message(content)}
	}
	return content, nil
}

func (c Client) Get(path string, into any) error {
	content, err := c.Call(http.MethodGet, path, nil)
	if err != nil {
		return err
	}
	if err := json.Unmarshal(content, into); err != nil {
		return fmt.Errorf("GET %s: unreadable response: %w", path, err)
	}
	return nil
}

func message(content []byte) string {
	var failure struct {
		Error struct{ Message string }
	}
	if json.Unmarshal(content, &failure) == nil && failure.Error.Message != "" {
		return failure.Error.Message
	}
	return strings.TrimSpace(string(content))
}
