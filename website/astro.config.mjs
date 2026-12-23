// @ts-check
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';
import starlightLlmsTxt from 'starlight-llms-txt';
import mermaid from 'astro-mermaid';
import { remarkHeadingId } from 'remark-custom-heading-id';
import remarkBasePath, { withBase } from './plugins/remark-base-path.mjs';

export const locales = {
  root: { label: 'English', lang: 'en' },
};

/* https://docs.netlify.com/configure-builds/environment-variables/#read-only-variables */
const NETLIFY_PREVIEW_SITE = process.env.CONTEXT !== 'production' && process.env.DEPLOY_PRIME_URL;
const site = process.env.SITE_URL || NETLIFY_PREVIEW_SITE || 'https://kakao.github.io/actionbase/';
const getBasePath = () => {
  try {
    const { pathname } = new URL(site);
    return pathname.endsWith('/') ? pathname : pathname + '/';
  } catch {
    return '/';
  }
};

const base = getBasePath();
const docsUrl = new URL(base, site).href;
const ogUrl = new URL('og.png?v=1', site).href;
const ogImageAlt =
  'Actionbase is a production-proven OLTP database serving tens of millions of users across Kakao.';

const redirects = {
  '/stories/kakaotalk-gift-wish/': '/stories/use-cases/kakaotalk-gift-wish/',
  '/stories/kakaotalk-gift-recent-views/': '/stories/use-cases/kakaotalk-gift-recent-views/',
  '/stories/kakaotalk-friends/': '/stories/use-cases/kakaotalk-friends/',
  '/stories/pipeline/': '/stories/engineering/pipeline/',
  '/stories/contracts/': '/stories/how-we-survived/contracts/',
  '/stories/shadow-testing/': '/stories/how-we-survived/shadow-testing/',
  '/stories/migration-verification/': '/stories/how-we-survived/migration-verification/',
  '/stories/hbase-consistency/': '/stories/how-we-survived/hbase-consistency/',
  '/stories/unified-graph/': '/stories/vision/unified-graph/',
};

export default defineConfig({
  site,
  base,
  trailingSlash: 'always',
  vite: {
    // PGlite loads modules and WASM files relative to the worker bundle.
    worker: { format: 'es' },
    optimizeDeps: { exclude: ['@electric-sql/pglite'] },
  },
  redirects: Object.fromEntries(
    Object.entries(redirects).map(([from, to]) => [from, withBase(to, base)])
  ),
  markdown: {
    remarkPlugins: [remarkHeadingId, [remarkBasePath, { base }]],
  },
  integrations: [
    mermaid({
      theme: 'forest',
      autoTheme: true,
      mermaidConfig: {
        flowchart: {
          curve: 'basis',
        },
      },
      iconPacks: [
        {
          name: 'logos',
          loader: () =>
            fetch('https://unpkg.com/@iconify-json/logos@1/icons.json').then((res) => res.json()),
        },
        {
          name: 'iconoir',
          loader: () =>
            fetch('https://unpkg.com/@iconify-json/iconoir@1/icons.json').then((res) => res.json()),
        },
      ],
    }),
    starlight({
      title: 'Actionbase',
      lastUpdated: true,
      editLink: {
        baseUrl: 'https://github.com/kakao/actionbase/edit/main/website/',
      },
      social: [{ icon: 'github', label: 'GitHub', href: 'https://github.com/kakao/actionbase' }],
      head: [
        {
          tag: 'meta',
          attrs: { property: 'og:image', content: ogUrl },
        },
        {
          tag: 'meta',
          attrs: { property: 'og:image:alt', content: ogImageAlt },
        },
      ],
      customCss: ['./src/assets/landing.css'],
      locales,
      sidebar: [
        {
          label: 'Getting Started',
          collapsed: true,
          items: ['introduction', 'quick-start', 'faq', 'for-rdb-users', 'llms-txt'],
        },
        { label: 'Design', collapsed: true, autogenerate: { directory: 'design' } },
        { label: 'Guides', collapsed: true, autogenerate: { directory: 'guides' } },
        { label: 'Provisioning', collapsed: true, autogenerate: { directory: 'provisioning' } },
        { label: 'Operations', collapsed: true, autogenerate: { directory: 'operations' } },
        { label: 'Internals', collapsed: true, autogenerate: { directory: 'internals' } },
        { label: 'API References', collapsed: true, autogenerate: { directory: 'api-references' } },
        { label: 'Project', collapsed: true, autogenerate: { directory: 'project' } },
        {
          label: 'Stories',
          collapsed: true,
          items: [
            'stories',
            {
              label: 'Use Cases',
              collapsed: true,
              autogenerate: { directory: 'stories/use-cases' },
            },
            {
              label: 'Engineering',
              collapsed: true,
              autogenerate: { directory: 'stories/engineering' },
            },
            {
              label: 'How We Survived',
              collapsed: true,
              autogenerate: { directory: 'stories/how-we-survived' },
            },
            { label: 'Vision', collapsed: true, autogenerate: { directory: 'stories/vision' } },
          ],
        },
        'community',
      ],
      components: {
        Head: './src/components/Head.astro',
        SiteTitle: './src/components/SiteTitle.astro',
        PageSidebar: './src/components/PageSidebar.astro',
        ThemeSelect: './src/components/ThemeSelect.astro',
        Footer: './src/components/Footer.astro',
      },
      expressiveCode: {
        // A single dark theme keeps code blocks on the terminal surface in both
        // light and dark site themes, matching the design mocks.
        themes: ['github-dark'],
        styleOverrides: {
          borderRadius: '10px',
          borderColor: 'transparent',
          codeBackground: '#1b1c2b',
          frames: {
            editorBackground: '#1b1c2b',
            terminalBackground: '#1b1c2b',
            editorActiveTabBackground: '#1b1c2b',
            terminalTitlebarBackground: '#1b1c2b',
            shadowColor: 'transparent',
          },
        },
      },
      plugins: [
        starlightLinksValidator({
          errorOnFallbackPages: false,
          exclude: [base],
        }),
        starlightLlmsTxt({
          description: 'Actionbase stores user interactions such as likes and follows.',
          details: [
            `- [Design likes in PostgreSQL](${docsUrl}AGENTS.md#learn-from-actionbase) without installing Actionbase.`,
            `- [Check retries and late writes](${docsUrl}api-references/scenarios.md) against examples generated from server tests.`,
            `- [See how tests guided the v4 rewrite](${docsUrl}stories/engineering/lighter-with-agents/).`,
          ].join('\n'),
          exclude: ['404', 'api-references/**'],
          promote: ['introduction', 'quick-start', 'design/**'],
          demote: ['api-references/**'],
          customSets: [
            {
              label: 'Core',
              paths: [
                'introduction',
                'quick-start',
                'faq',
                'for-rdb-users',
                'llms-txt',
                'design/**',
                'internals/**',
                'provisioning/**',
                'operations/**',
                'guides/**',
                'community',
                'project/**',
              ],
              description: 'Core documentation without API reference',
            },
            {
              label: 'API',
              paths: ['api-references/**'],
              description: 'API reference documentation',
            },
          ],
        }),
      ],
    }),
  ],
});
