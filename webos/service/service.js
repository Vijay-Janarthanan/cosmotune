'use strict'

const Service = require('webos-service')
const { name } = require('./package.json')
const { browse } = require('./catalogue')
const { openPlayer } = require('./player')

const service = new Service(name)
function register(method, action) {
  service.register(method, async message => {
    try {
      const data = await action(message.payload)
      message.respond({ returnValue: true, data })
    } catch (error) {
      // Avoid propagating request URLs or response bodies to other apps or system logs.
      message.respond({ returnValue: false, errorCode: 1, errorText: 'Source unavailable' })
    }
  })
}
register('browse', browse)
register('player', openPlayer)
register('text', require('./books').text)
register('link', require('./link').link)
register('release', require('./releases').checkRelease)
