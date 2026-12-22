package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"strings"

	"github.com/kakao/actionbase/internal/api"
	"github.com/kakao/actionbase/internal/load"
	"github.com/kakao/actionbase/internal/metadata"
)

var Version = "dev"

const usage = `usage: actionbase [--host URL] <command>

  get    <path>                    read
  post   <path> [body|@file|-]     create, write
  put    <path> [body|@file|-]     change
  delete <path>                    remove
  load   <file.yaml>               send the requests listed in a file
  metadata export --from URL [--namespace ns]
  metadata import --to URL [--dry-run] <metadata.yaml>

A path without a leading slash is below /v4/, as in "get databases".
--host defaults to $ACT_HOST, then http://localhost:8080.
$ACT_API_KEY is sent as the Authorization header.`

var errUsage = errors.New(usage)

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(args []string) error {
	flags := flag.NewFlagSet("actionbase", flag.ContinueOnError)
	host := flags.String("host", env("ACT_HOST", "http://localhost:8080"), "server address")
	version := flags.Bool("version", false, "print the version")
	if err := flags.Parse(args); err != nil {
		return errUsage
	}
	if *version {
		fmt.Println("v" + Version)
		return nil
	}
	if flags.NArg() < 2 {
		return errUsage
	}
	command, rest := flags.Arg(0), flags.Args()[1:]
	switch command {
	case "get", "delete":
		if len(rest) != 1 {
			return errUsage
		}
		return send(client(*host), command, rest[0], nil)
	case "post", "put":
		if len(rest) > 2 {
			return errUsage
		}
		body, err := read(rest[1:])
		if err != nil {
			return err
		}
		return send(client(*host), command, rest[0], body)
	case "load":
		if len(rest) != 1 {
			return errUsage
		}
		return load.File(client(*host), rest[0], os.Stdout)
	case "metadata":
		return runMetadata(rest[0], rest[1:])
	}
	return errUsage
}

func runMetadata(command string, args []string) error {
	flags := flag.NewFlagSet("metadata "+command, flag.ContinueOnError)
	switch command {
	case "export":
		from := flags.String("from", "", "address of the v3 server")
		namespace := flags.String("namespace", "", "HBase namespace for storage that does not name one")
		if flags.Parse(args) != nil || *from == "" || flags.NArg() != 0 {
			return errUsage
		}
		return metadata.Export(client(*from), *namespace, os.Stdout, os.Stderr)
	case "import":
		to := flags.String("to", "", "address of the v4 server")
		dryRun := flags.Bool("dry-run", false, "show what would change")
		if flags.Parse(args) != nil || *to == "" || flags.NArg() != 1 {
			return errUsage
		}
		return metadata.Import(client(*to), flags.Arg(0), *dryRun, os.Stdout)
	}
	return errUsage
}

func client(host string) api.Client {
	return api.Client{Host: strings.TrimRight(host, "/"), Key: os.Getenv("ACT_API_KEY")}
}

func send(client api.Client, method, path string, body []byte) error {
	if !strings.HasPrefix(path, "/") {
		path = "/v4/" + path
	}
	response, err := client.Call(strings.ToUpper(method), path, body)
	if err != nil {
		return err
	}
	var pretty bytes.Buffer
	if json.Indent(&pretty, response, "", "  ") != nil {
		pretty.Write(response)
	}
	if pretty.Len() > 0 {
		fmt.Println(pretty.String())
	}
	return nil
}

func read(args []string) ([]byte, error) {
	switch {
	case len(args) == 0:
		return nil, nil
	case args[0] == "-":
		return io.ReadAll(os.Stdin)
	case strings.HasPrefix(args[0], "@"):
		return os.ReadFile(args[0][1:])
	}
	return []byte(args[0]), nil
}

func env(name, fallback string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return fallback
}
