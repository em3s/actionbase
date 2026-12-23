import type { APIRoute } from 'astro';
import { getEntry } from 'astro:content';

// Serves the API Scenarios page as plain Markdown. The llms.txt files drop its line breaks.
export const GET: APIRoute = async () => {
  const page = await getEntry('docs', 'api-references/scenarios');
  if (!page) throw new Error('api-references/scenarios.md is missing');
  return new Response(`# ${page.data.title}\n\n${page.body}\n`, {
    headers: { 'Content-Type': 'text/markdown; charset=utf-8' },
  });
};
