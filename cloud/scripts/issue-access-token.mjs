throw new Error(
  "Static beta JWT issuance has been retired. Create a one-time device pairing code instead: " +
  "node scripts/create-pairing-code.mjs <owner-or-user-id> [minutes: 5-60]."
);
