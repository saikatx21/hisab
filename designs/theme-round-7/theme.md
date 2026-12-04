# Hisab app: colour themes

Five multi-colour themes. Each has the same 12 tokens, so switching themes only means swapping one block.

Rules that apply to every theme:

- Green is only for credit / received / profit.
- Red is only for debit / paid out / loss. Do not use it for buttons.
- Amber / yellow is only for pending / due / warning.

---

## Theme 1: Fresh finance (blue, sky, green, amber)

Best all-rounder. Trustworthy, clear money colours.

| Token | Hex |
|---|---|
| Primary | `#1D4ED8` |
| Secondary | `#0EA5E9` |
| Accent | `#F59E0B` |
| Credit | `#16A34A` |
| Debit | `#DC2626` |
| Pending | `#D97706` |
| Page | `#F8FAFC` |
| Surface | `#FFFFFF` |
| Border | `#E2E8F0` |
| Text | `#0F172A` |
| Text muted | `#64748B` |
| On primary | `#FFFFFF` |

```css
:root[data-theme="fresh-finance"], :root {
  --primary: #1D4ED8;
  --secondary: #0EA5E9;
  --accent: #F59E0B;
  --credit: #16A34A;
  --debit: #DC2626;
  --pending: #D97706;
  --page: #F8FAFC;
  --surface: #FFFFFF;
  --border: #E2E8F0;
  --text: #0F172A;
  --text-muted: #64748B;
  --on-primary: #FFFFFF;
  --credit-bg: #DCFCE7;  --credit-text: #14532D;
  --debit-bg: #FEE2E2;   --debit-text: #7F1D1D;
  --pending-bg: #FEF3C7; --pending-text: #78350F;
}
```

---

## Theme 2: Teal, sky, coral

Friendly and modern.

| Token | Hex |
|---|---|
| Primary | `#0F766E` |
| Secondary | `#38BDF8` |
| Accent | `#F97316` |
| Credit | `#22C55E` |
| Debit | `#E11D48` |
| Pending | `#EA580C` |
| Page | `#F0FDFA` |
| Surface | `#FFFFFF` |
| Border | `#CCFBF1` |
| Text | `#134E4A` |
| Text muted | `#5E7C7A` |
| On primary | `#FFFFFF` |

```css
:root[data-theme="teal-coral"] {
  --primary: #0F766E;
  --secondary: #38BDF8;
  --accent: #F97316;
  --credit: #22C55E;
  --debit: #E11D48;
  --pending: #EA580C;
  --page: #F0FDFA;
  --surface: #FFFFFF;
  --border: #CCFBF1;
  --text: #134E4A;
  --text-muted: #5E7C7A;
  --on-primary: #FFFFFF;
  --credit-bg: #DCFCE7;  --credit-text: #14532D;
  --debit-bg: #FFE4E6;   --debit-text: #881337;
  --pending-bg: #FFEDD5; --pending-text: #7C2D12;
}
```

---

## Theme 3: Navy, gold, emerald

Premium and serious. Good for business or shop use.

| Token | Hex |
|---|---|
| Primary | `#0B1F3A` |
| Secondary | `#2563EB` |
| Accent (gold) | `#D4A017` |
| Credit | `#059669` |
| Debit | `#BE123C` |
| Pending | `#B45309` |
| Page | `#F9FAFB` |
| Surface | `#FFFFFF` |
| Border | `#E5E7EB` |
| Text | `#0B1F3A` |
| Text muted | `#6B7280` |
| On primary | `#FFFFFF` |

```css
:root[data-theme="navy-gold"] {
  --primary: #0B1F3A;
  --secondary: #2563EB;
  --accent: #D4A017;
  --credit: #059669;
  --debit: #BE123C;
  --pending: #B45309;
  --page: #F9FAFB;
  --surface: #FFFFFF;
  --border: #E5E7EB;
  --text: #0B1F3A;
  --text-muted: #6B7280;
  --on-primary: #FFFFFF;
  --credit-bg: #D1FAE5;  --credit-text: #064E3B;
  --debit-bg: #FFE4E6;   --debit-text: #881337;
  --pending-bg: #FDF3CC; --pending-text: #5C4400;
}
```

---

## Theme 4: Indigo, sky, yellow

Bright and playful.

| Token | Hex |
|---|---|
| Primary | `#4338CA` |
| Secondary | `#38BDF8` |
| Accent | `#FACC15` |
| Credit | `#16A34A` |
| Debit | `#EF4444` |
| Pending | `#CA8A04` |
| Page | `#F5F7FF` |
| Surface | `#FFFFFF` |
| Border | `#E0E7FF` |
| Text | `#1E1B4B` |
| Text muted | `#6366A0` |
| On primary | `#FFFFFF` |

```css
:root[data-theme="indigo-sky"] {
  --primary: #4338CA;
  --secondary: #38BDF8;
  --accent: #FACC15;
  --credit: #16A34A;
  --debit: #EF4444;
  --pending: #CA8A04;
  --page: #F5F7FF;
  --surface: #FFFFFF;
  --border: #E0E7FF;
  --text: #1E1B4B;
  --text-muted: #6366A0;
  --on-primary: #FFFFFF;
  --credit-bg: #DCFCE7;  --credit-text: #14532D;
  --debit-bg: #FEE2E2;   --debit-text: #7F1D1D;
  --pending-bg: #FEF9C3; --pending-text: #713F12;
}
```

---

## Theme 5: Charcoal, blue, yellow

Calmest. Neutral base makes green and red amounts stand out most.

| Token | Hex |
|---|---|
| Primary | `#1F2937` |
| Secondary | `#2563EB` |
| Accent | `#EAB308` |
| Credit | `#16A34A` |
| Debit | `#DC2626` |
| Pending | `#CA8A04` |
| Page | `#F9FAFB` |
| Surface | `#FFFFFF` |
| Border | `#E5E7EB` |
| Text | `#111827` |
| Text muted | `#6B7280` |
| On primary | `#FFFFFF` |

```css
:root[data-theme="charcoal-blue"] {
  --primary: #1F2937;
  --secondary: #2563EB;
  --accent: #EAB308;
  --credit: #16A34A;
  --debit: #DC2626;
  --pending: #CA8A04;
  --page: #F9FAFB;
  --surface: #FFFFFF;
  --border: #E5E7EB;
  --text: #111827;
  --text-muted: #6B7280;
  --on-primary: #FFFFFF;
  --credit-bg: #DCFCE7;  --credit-text: #14532D;
  --debit-bg: #FEE2E2;   --debit-text: #7F1D1D;
  --pending-bg: #FEF9C3; --pending-text: #713F12;
}
```

---

## Usage

Switch theme by setting the attribute on the root element:

```js
document.documentElement.setAttribute('data-theme', 'navy-gold');
```

Theme names: `fresh-finance`, `teal-coral`, `navy-gold`, `indigo-sky`, `charcoal-blue`.

Note: Theme 1 is also set as the default on `:root`, so the app has colours before any theme is chosen.
