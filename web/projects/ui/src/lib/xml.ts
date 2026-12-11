/**
 * An XML text read in the browser for the imports that read a file's parts (the XLSX reader's, a FEL DTE's XML of UC-INT-002): the
 * browser's own parser, with a document type or an entity declaration refused before parsing (no entity is ever expanded) and a
 * parse error answered as such. Pure functions; nothing is uploaded.
 */

export type XmlProblem = 'DOCTYPE' | 'NOT_XML';

/** Why an XML text was refused. */
export class XmlError extends Error {
  constructor(readonly problem: XmlProblem) {
    super(problem);
  }
}

/** The document of [text]: a `DOCTYPE` or `ENTITY` declaration is refused (`DOCTYPE`), and so is text that does not parse (`NOT_XML`). */
export function parseXmlDocument(text: string): Document {
  if (/<!\s*(DOCTYPE|ENTITY)/i.test(text)) throw new XmlError('DOCTYPE');
  const document = new DOMParser().parseFromString(text, 'application/xml');
  if (document.getElementsByTagName('parsererror').length > 0 || !document.documentElement) throw new XmlError('NOT_XML');
  return document;
}

/** The element children of [parent] whose local name is [name] (any namespace prefix). */
export function childrenNamed(parent: Element, name: string): Element[] {
  return Array.from(parent.children).filter((child) => child.localName === name);
}

/** The first element under [root] (itself excluded) whose local name is [name], in document order; null when none. */
export function firstNamed(root: Element | Document, name: string): Element | null {
  const all = root.getElementsByTagNameNS('*', name);
  return all.length > 0 ? all[0] : null;
}

/** Every element under [root] whose local name is [name], in document order. */
export function allNamed(root: Element | Document, name: string): Element[] {
  return Array.from(root.getElementsByTagNameNS('*', name));
}
