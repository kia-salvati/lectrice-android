// Writes app/src/main/assets/licenses/rust-crates.txt: every Rust crate that liblectrice_ffi.so is built from, with the license
// files it ships. Run it again when Cargo.lock changes (`LicensesTest` compares the two). Usage: node scripts/licenses.mjs
import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const OUT = join(ROOT, 'app/src/main/assets/licenses/rust-crates.txt');
const TARGET = 'aarch64-linux-android';
const LIBRARY = 'lectrice-ffi';
const OUR_CRATES = /^lectrice-/;
const LICENSE_FILE = /^(licen[cs]e|copying|notice|copyright)([-_.].*)?$/i;
const METADATA_BUFFER_BYTES = 512 * 1024 * 1024;
const LINE = '-'.repeat(40);
// The IJG license of jpeg-encoder asks for this sentence.
const HEAD = 'This software is based in part on the work of the Independent JPEG Group.';

const metadata = JSON.parse(
  execFileSync('cargo', ['metadata', '--format-version', '1', '--locked', '--filter-platform', TARGET], {
    cwd: ROOT,
    encoding: 'utf8',
    maxBuffer: METADATA_BUFFER_BYTES,
  }),
);
const packages = new Map(metadata.packages.map((pkg) => [pkg.id, pkg]));
const nodes = new Map(metadata.resolve.nodes.map((node) => [node.id, node]));
const library = metadata.packages.find((pkg) => pkg.name === LIBRARY);
const shipped = new Set([library.id]);
for (const id of shipped) {
  for (const dep of nodes.get(id).deps) if (dep.dep_kinds.some((kind) => kind.kind === null)) shipped.add(dep.pkg);
}

const crates = [...shipped]
  .map((id) => packages.get(id))
  .filter((pkg) => !OUR_CRATES.test(pkg.name))
  .map((pkg) => ({ label: `${pkg.name} ${pkg.version}`, license: pkg.license ?? 'see its license file', dir: dirname(pkg.manifest_path) }))
  .sort((a, b) => (a.label < b.label ? -1 : 1));

const usersOf = new Map();
for (const crate of crates) {
  for (const name of readdirSync(crate.dir).filter((name) => LICENSE_FILE.test(name)).sort()) {
    const text = readFileSync(join(crate.dir, name), 'utf8').replace(/\r/g, '').trimEnd();
    usersOf.set(text, [...(usersOf.get(text) ?? []), crate.label]);
  }
}

const list = crates.map((crate) => `${crate.label} (${crate.license})`).join('\n');
const texts = [...usersOf].map(([text, users]) => `${LINE}\n${users.join(', ')}\n${LINE}\n\n${text}`).join('\n\n');
writeFileSync(OUT, `${HEAD}\n\n${list}\n\n${texts}\n`);
console.log(`${crates.length} crates, ${usersOf.size} texts`);
