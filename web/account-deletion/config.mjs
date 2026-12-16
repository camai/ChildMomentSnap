// Set only this site's Supabase origin and publishable key when configuring the site.
// Never put a server, service-role or cleanup secret in these files.
export const config = Object.freeze({
  url: "",
  publishableKey: "",
  // Optional verified HTTPS support page on the same site. No account data is appended.
  supportUrl: "",
});
