/* Presentation-only name formatting shared by the browser screens. */
function displayName(value) {
  return String(value == null ? '' : value)
    .trim()
    .replace(/\s+/g, ' ')
    .split(' ')
    .filter(Boolean)
    .map(function (word) {
      var lower = word.toLocaleLowerCase();
      // Keep existing mixed case and all-uppercase acronyms/branding intact.
      return word === lower
        ? lower.charAt(0).toLocaleUpperCase() + lower.slice(1)
        : word;
    })
    .join(' ');
}
