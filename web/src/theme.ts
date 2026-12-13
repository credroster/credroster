import { createTheme, type MantineColorsTuple } from '@mantine/core';

const font = '"IBM Plex Sans", system-ui, -apple-system, "Segoe UI", Roboto, sans-serif';

// Deep teal. Shade 7 (#0f766e) is the light-mode accent, shade 5 the dark-mode accent.
const teal: MantineColorsTuple = [
  '#e3f4f2',
  '#c5e8e4',
  '#9bd6cf',
  '#6cc2b9',
  '#41b0a5',
  '#14b8a6',
  '#0d9488',
  '#0f766e',
  '#115e59',
  '#134e4a',
];

// Cool slate neutrals with a faint teal bias, for the dark surfaces.
const dark: MantineColorsTuple = [
  '#e3ebeb',
  '#b9c6c7',
  '#92a3a5',
  '#6f8284',
  '#4f6567',
  '#35484a',
  '#233031',
  '#141c1d',
  '#0d1415',
  '#080d0e',
];

export const theme = createTheme({
  colors: { teal, dark },
  primaryColor: 'teal',
  primaryShade: { light: 7, dark: 5 },
  fontFamily: font,
  // Code, snippets and claim values only.
  fontFamilyMonospace: '"IBM Plex Mono", ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
  headings: { fontFamily: font, fontWeight: '600' },
  defaultRadius: 'sm',
  // An explicit line height keeps text vertically centred in buttons and inputs.
  lineHeights: { xs: '1.4', sm: '1.45', md: '1.5', lg: '1.5', xl: '1.5' },
  components: {
    Button: { defaultProps: { fw: 500 } },
    Paper: { defaultProps: { withBorder: true, shadow: 'none' } },
    Card: { defaultProps: { withBorder: true, shadow: 'none' } },
    Modal: { defaultProps: { overlayProps: { blur: 2 } } },
    Table: { defaultProps: { highlightOnHover: true } },
  },
});
