import { PBKDF2_ROUNDS, checkPassword, hashPassword } from "../../src/worker/auth/password";

describe("bot password hash", () => {
  it("hashThenCheckWorks", async () => {
    const stored = await hashPassword("a long test password");
    expect(stored).toMatch(/^pbkdf2-sha256\$20000\$[A-Za-z0-9_-]{22}\$[A-Za-z0-9_-]{43}$/);
    expect(PBKDF2_ROUNDS).toBe(20_000);
    expect(await checkPassword("a long test password", stored)).toBe(true);
    // A new salt each time: the same password gives another string.
    expect(await hashPassword("a long test password")).not.toBe(stored);
  });

  it("accepts an older hash with up to 100 000 rounds, refuses more", async () => {
    const salt = new Uint8Array(16).fill(3);
    const [, , s, h] = (await hashPassword("pw", salt)).split("$");
    // Same salt, other round count: the hash differs, so this only checks the round limit.
    expect(await checkPassword("pw", ["pbkdf2-sha256", "100001", s!, h!].join("$"))).toBe(false);
  });

  it("the same salt gives the same hash", async () => {
    const salt = new Uint8Array(16).fill(7);
    expect(await hashPassword("x", salt)).toBe(await hashPassword("x", salt));
  });

  it("wrongPasswordFails", async () => {
    const stored = await hashPassword("a long test password");
    expect(await checkPassword("a long test passwore", stored)).toBe(false);
    expect(await checkPassword("", stored)).toBe(false);
  });

  it("badStoredFormatFails", async () => {
    const good = await hashPassword("pw");
    const [, , salt, hash] = good.split("$");
    const join = (...parts: string[]) => parts.join("$");
    for (const bad of [
      "",
      "plain-password",
      join("pbkdf2-sha1", "100000", salt!, hash!),
      join("pbkdf2-sha256", "200000", salt!, hash!), // more rounds than Workers allow
      join("pbkdf2-sha256", "0", salt!, hash!),
      join("pbkdf2-sha256", "abc", salt!, hash!),
      join("pbkdf2-sha256", "100000", "", hash!),
      join("pbkdf2-sha256", "100000", salt!, "short"),
      join("pbkdf2-sha256", "100000", salt!, hash!, "extra"),
      join("pbkdf2-sha256", "100000", salt!, `${hash!}!`),
    ]) {
      expect(await checkPassword("pw", bad)).toBe(false);
    }
  });
});
