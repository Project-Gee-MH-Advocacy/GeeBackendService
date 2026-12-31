'use strict'

// Deliberately self-contained. Only this file is packaged for personal AWS.
// Each named scenario is a public test fixture, never a browser request.
exports.handler = async function handler(event) {
  if (!event || Object.keys(event).length !== 1 || !Object.hasOwn(event, 'scenario')) {
    return { state: 'offline' }
  }
  switch (event.scenario) {
    case 'ready': return { state: 'ready' }
    case 'review':
      // Same example as GeeTestingPlatform/web/consent.cjs.
      return {
        state: 'answered',
        answer: 'A review panel decides whether detention should continue.',
        ask: 'How do I get help with a review hearing?',
        cite: ['A25'],
        proof: [[1, 'A25', 'whether the detention of the patient should continue']]
      }
    case 'withhold': return { state: 'withheld', findings: '2' }
    default: return { state: 'offline' }
  }
}
