/** The breakpoints for CDK BreakpointObserver; same ranges as the bp mixins (tokens.json `breakpoint`, foundations.md). */
export const BREAKPOINTS = {
  belowMd: '(max-width: 959px)', // design-audit-ignore: mirrors tokens.json sm-max for BreakpointObserver
  xs: '(max-width: 599px)' // design-audit-ignore: mirrors tokens.json xs-max for BreakpointObserver
} as const;
