import js from '@eslint/js';
import globals from 'globals';
import reactHooks from 'eslint-plugin-react-hooks';
import reactRefresh from 'eslint-plugin-react-refresh';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  // `node_modules*/**` is not redundant with the default ignore: a Finder copy of this
  // package's dependencies sits beside it under a name containing a space, and ESLint only
  // skips directories spelled exactly `node_modules`.
  { ignores: ['dist/**', 'node_modules/**', 'node_modules*/**'] },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['**/*.ts', '**/*.tsx'],
    languageOptions: {
      ecmaVersion: 2022,
      sourceType: 'module',
      globals: { ...globals.browser },
    },
    plugins: { 'react-hooks': reactHooks, 'react-refresh': reactRefresh },
    rules: {
      ...reactHooks.configs.recommended.rules,
      'react-refresh/only-export-components': ['warn', { allowConstantExport: true }],
      // 54 sites when this config landed, 38 of them in src/lib/api.ts. Error level would have
      // made the gate red on the day it was introduced, so the debt is a warning with a number
      // in TODO.md item 13 rather than an ignored rule.
      '@typescript-eslint/no-explicit-any': 'warn',
    },
  },
  {
    files: ['vite.config.ts', 'eslint.config.js'],
    languageOptions: { globals: { ...globals.node } },
  },
);
