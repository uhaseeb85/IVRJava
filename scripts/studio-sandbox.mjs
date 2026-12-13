// Run from a checkout with Node 22 and Maven. Each invocation owns a fresh folder.
import { cpSync, mkdtempSync, mkdirSync, existsSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

process.chdir(fileURLToPath(new URL('../', import.meta.url)))
const args = process.argv.slice(2)
const port = Number(args.find(arg => arg !== '--prepare-only') ?? 8187)
if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Choose a port from 1024 to 65535.')

mkdirSync('target', {recursive:true})
const folder = mkdtempSync('target/studio-sandbox-').replaceAll('\\', '/')
for (const name of ['brands','transfers']) {
  cpSync('config/'+name, folder+'/'+name, {recursive:true})
}
const database = folder+'/studio.db'
if (existsSync(database)) throw new Error('Sandbox database already exists.')
console.log('New Studio sandbox in '+folder)
console.log('SQLite file on startup '+database)
if (args.includes('--prepare-only')) process.exit(0)

const properties = [
  '--server.address=127.0.0.1',
  '--server.port='+port,
  '--spring.datasource.url=jdbc:sqlite:'+database,
  '--ivr.brands.config-dir=./'+folder+'/brands',
  '--ivr.transfer.config-dir=./'+folder+'/transfers',
  '--studio.environment=Sandbox',
  '--studio.expected-readers=',
  '--studio.reader-id=',
  '--studio.mail-from=',
  '--server.servlet.session.cookie.name=IVR_SANDBOX',
]
console.log('Open http://127.0.0.1:'+port+'/ after startup')
const windows = process.platform === 'win32'
const settings = '-Dspring-boot.run.arguments='+properties.join(' ')
// Windows Maven is a command file. The only variable input is the validated numeric port.
const result = spawnSync(windows ? 'mvn.cmd' : 'mvn', [
  'spring-boot:run', windows ? '"'+settings+'"' : settings,
], {stdio:'inherit',shell:windows})
if (result.error) throw result.error
process.exitCode = result.status ?? 1
