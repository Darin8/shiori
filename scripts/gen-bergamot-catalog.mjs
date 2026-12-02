// Regenerates app/src/main/assets/translate/bergamot-catalog.json: the Firefox Translations models Shiori offers for
// download, with the URL, gzip flag, uncompressed size and SHA-256 of every file.
//
// Usage: node scripts/gen-bergamot-catalog.mjs <empty-download-dir>
//
// Reads Mozilla's public manifest (db/models.json in the moz-fx-translations-data bucket), picks the "base-memory"
// release model for each direction below, downloads every file into the given directory, gunzips it and hashes it.
// Mozilla's manifest only hashes the model files, so this is where the vocab and shortlist hashes come from; the
// model hashes are checked against Mozilla's. Never points at PlayTranslate's CDN.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import crypto from 'node:crypto';
import {fileURLToPath} from 'node:url';

const MANIFEST = 'https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json';
// ja-en for reading Japanese; en-xx for each other target language, so ja→xx pivots through English.
const DIRECTIONS = ['ja-en', 'en-ja', 'en-zh', 'en-ko', 'en-es', 'en-fr', 'en-de'];
// File roles in the manifest; the app finds files by name pattern, so order only matters for readability.
const ROLES = ['model', 'vocab', 'srcVocab', 'trgVocab', 'lexicalShortlist'];

const dir = path.resolve(process.argv[2] ?? '');
if (!process.argv[2]) { console.error('usage: node gen-bergamot-catalog.mjs <download-dir>'); process.exit(1); }
fs.mkdirSync(dir, {recursive: true});
const out = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'app/src/main/assets/translate/bergamot-catalog.json');

const manifest = await (await fetch(MANIFEST)).json();
const base = manifest.baseUrl.replace(/\/$/, '');

/** Prefer the Android release, then any release; base-memory only (the app loads it as 6/4/2/8). */
function pick(direction) {
    const all = (manifest.models[direction] ?? []).filter(m => m.architecture === 'base-memory' && /^Release/.test(m.releaseStatus ?? ''));
    return all.find(m => m.releaseStatus === 'Release Android') ?? all[0];
}

async function fetchAndHash(url, gzFile) {
    if (!fs.existsSync(gzFile)) {
        const r = await fetch(url);
        if (!r.ok) throw new Error(`${r.status} ${url}`);
        fs.writeFileSync(gzFile, Buffer.from(await r.arrayBuffer()));
    }
    const raw = zlib.gunzipSync(fs.readFileSync(gzFile));
    return {size: raw.length, sha256: crypto.createHash('sha256').update(raw).digest('hex')};
}

const directions = {};
for (const d of DIRECTIONS) {
    const m = pick(d);
    if (!m) throw new Error(`no base-memory release for ${d}`);
    const files = [];
    for (const role of ROLES) {
        const f = m.files[role];
        if (!f) continue;
        const url = `${base}/${f.path}`;
        const name = path.basename(f.path).replace(/\.gz$/, '');
        const {size, sha256} = await fetchAndHash(url, path.join(dir, `${d}.${path.basename(f.path)}`));
        if (f.uncompressedHash && f.uncompressedHash !== sha256) throw new Error(`hash mismatch for ${url}`);
        if (f.uncompressedSize && f.uncompressedSize !== size) throw new Error(`size mismatch for ${url}`);
        files.push({name, url, gzip: f.path.endsWith('.gz'), size, sha256});
        console.log(`${d} ${name} ${size} ${sha256}`);
    }
    directions[d] = {releaseStatus: m.releaseStatus, files};
}

fs.mkdirSync(path.dirname(out), {recursive: true});
fs.writeFileSync(out, JSON.stringify({version: 1, source: MANIFEST, generated: manifest.generated, directions}, null, 2) + '\n');
console.log('wrote', out);
