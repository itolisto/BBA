import { PERMISSION_AREAS, areaOf, groupPermissions } from './permission-groups';

/** One row of the matrix of profiles: a resource and, for each profile in column order, the actions it holds on it (none: empty). */
export interface MatrixRow {
  readonly resource: string;
  readonly cells: readonly (readonly string[])[];
}

/** The rows of one area, under its heading. */
export interface MatrixArea {
  readonly area: string;
  readonly rows: readonly MatrixRow[];
}

/**
 * The profiles side by side (AUTH-06): one row per resource any profile holds, the areas in [PERMISSION_AREAS]' order and `other`
 * last, a resource in the order a profile's card used to list it. [include] cuts the rows (the screen's text filter); an area with
 * no row left is left out.
 */
export function permissionMatrix(
  profiles: readonly { readonly permissions: readonly string[] }[],
  include: (resource: string) => boolean = () => true
): MatrixArea[] {
  const perProfile = profiles.map(
    (profile) => new Map(groupPermissions(profile.permissions).map((group) => [group.resource, group.actions]))
  );
  const resources = groupPermissions(profiles.flatMap((profile) => profile.permissions)).map((group) => group.resource);
  const areas = new Map<string, MatrixRow[]>();
  for (const resource of resources) {
    if (!include(resource)) continue;
    const area = areaOf(resource);
    areas.set(area, [...(areas.get(area) ?? []), { resource, cells: perProfile.map((held) => held.get(resource) ?? []) }]);
  }
  return [...PERMISSION_AREAS, 'other'].flatMap((area) => (areas.has(area) ? [{ area, rows: areas.get(area)! }] : []));
}
