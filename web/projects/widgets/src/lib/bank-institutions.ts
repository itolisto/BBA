/**
 * The list of banks a bank account and a supplier pick their bank from (BR-PAY-042, slice 14b-5): the codes of the backend's
 * `org.api.BankInstitutions`, provisional until the treasurer confirms the list. The code is what the API stores; the name is a
 * proper noun and is shown as it is.
 */
export interface BankInstitution {
  readonly code: string;
  readonly name: string;
}

export const BANK_INSTITUTIONS: readonly BankInstitution[] = [
  { code: 'BI', name: 'Banco Industrial' },
  { code: 'BAC', name: 'BAC Credomatic' },
  { code: 'GYT', name: 'G&T Continental' },
  { code: 'INTERNACIONAL', name: 'Banco Internacional' },
  { code: 'BANRURAL', name: 'Banrural' },
  { code: 'BANTRAB', name: 'Bantrab' },
  { code: 'PROMERICA', name: 'Banco Promerica' },
  { code: 'AGROMERCANTIL', name: 'Banco Agromercantil' },
  { code: 'VIVIBANCO', name: 'Vivibanco' },
  { code: 'CITIBANK', name: 'Citibank' },
  { code: 'INTERBANCO', name: 'Interbanco' },
  { code: 'AZTECA', name: 'Banco Azteca' }
];

/** The picker's options: every bank of the list, by its code. */
export function bankOptions(): { value: string; label: string }[] {
  return BANK_INSTITUTIONS.map((bank) => ({ value: bank.code, label: bank.name }));
}

/** The name of [code] in the list, or the code itself when it is not there. */
export function bankName(code: string | null | undefined): string {
  if (!code) return '';
  return BANK_INSTITUTIONS.find((bank) => bank.code === code)?.name ?? code;
}
