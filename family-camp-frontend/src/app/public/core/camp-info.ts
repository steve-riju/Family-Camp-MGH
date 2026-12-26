/**
 * Venue and public contact details shown on the public site (docs/03 §3 venue/organiser, §5 payment help).
 * Edit here and redeploy to change them.
 *
 * TODO before production: CONTACTS.email is a placeholder (abc@gmail.com) and must be replaced.
 * Emails sent to participants use the help phone/email in admin Event settings instead.
 */
export const VENUE = {
  name: 'His Rest',
  place: 'Saranthangi',
  /** Google Maps embed for His Rest (Devashanti). */
  mapEmbedUrl:
    'https://www.google.com/maps/embed?pb=!1m18!1m12!1m3!1d3928.138414579568!2d78.15500759999999!3d10.0877429!2m3!1f0!2f0!3f0'
    + '!3m2!1i1024!2i768!4f13.1!3m3!1m2!1s0x3b00b901e9b58831%3A0x830e7a3167be19e0!2sHis%20Rest%20(Devashanti)!5e0!3m2!1sen!2sin'
    + '!4v1797966205446!5m2!1sen!2sin',
  mapLink: 'https://www.google.com/maps/search/?api=1&query=10.0877429,78.1550076',
} as const;

export const CONTACTS = {
  general: ['+91 95855 33981', '+91 94430 38118'],
  accommodation: ['+91 94477 95836', '+91 85900 89384'],
  payment: ['+91 85900 89384'],
  email: 'familycampmgh@gmail.com',
} as const;

/**
 * Camp speakers, in display order. Names and places are translated in public/i18n (home.speakers.<id>.name/place);
 * initials are shown in place of a photograph.
 */
export const SPEAKERS = [
  { id: 'christonPrabhu', initials: 'CP' },
  { id: 'salaman', initials: 'S' },
] as const;

export type ContactGroup = 'general' | 'accommodation' | 'payment';

/** "+91 95855 33981" → "tel:+919585533981". */
export function telHref(phone: string): string {
  return 'tel:' + phone.replace(/[^\d+]/g, '');
}
