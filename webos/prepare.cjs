// Keep Orbit's faces and their original licences in one place in the repository.
const fs = require('node:fs')
const path = require('node:path')
const out = path.join(__dirname, 'app', 'fonts')
fs.mkdirSync(out, { recursive: true })
for (const source of [
  'sharedUi/src/commonMain/composeResources/font/archivo_variable.ttf',
  'sharedUi/src/commonMain/composeResources/font/hanken_grotesk_variable.ttf',
  'licenses/Archivo-OFL.txt',
  'licenses/HankenGrotesk-OFL.txt',
]) {
  fs.copyFileSync(path.resolve(__dirname, '..', source), path.join(out, path.basename(source)))
}
