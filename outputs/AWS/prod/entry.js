// This script is included only in the two public sign-in forms.
(function () {
 const form = document.getElementById('auth')
 if (!form) return
 const login = form.closest('.login')
 const card = form.querySelector('#advocacy')
 const layout = form.querySelector('#patient-layout')
 if (layout) {
  login.classList.add('role-entry')
  const parts = layout.content
  // Keep all four choices directly below the story on the general login.
  // The direct patient endpoint never receives these navigation elements.
  form.after(...login.querySelectorAll('.guide-strip, button.gee-launch'))
  card.querySelector('p').remove()
  card.querySelector('label[for="nickname"]').replaceWith(parts)
  layout.remove()
  const field = card.querySelector('#nickname')
  field.setAttribute('aria-describedby', 'nickhelp')
  const guest = document.createElement('div')
  guest.id = 'guest'
  guest.append(...card.childNodes)
  card.append(guest)
 } else if (/^\/get-help\/?$/.test(location.pathname) && form.elements.role?.type === 'hidden' && form.elements.role.value === '3') {
  // The direct route has a single patient role. Keep the shared form and consent handlers.
  login.classList.add('direct-entry')
  const title = login.querySelector('h1')
  const banner = document.createElement('div')
  banner.className = 'entry-sky'
  title.before(banner)
  banner.append(title)
  banner.insertAdjacentHTML('beforeend', '<p>Open the Project&nbsp;Gee guide to your rights in&nbsp;B.C.</p>' + "__PATIENT_INLET__")
  const label = card.querySelector('label[for="nickname"]')
  const row = document.createElement('div')
  row.className = 'nickline'
  label.before(row)
  row.append(label)
  const privacy = document.createElement('a')
  privacy.href = '/rights/privacy'
  privacy.tabIndex = 0
  privacy.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="M5 10h14v11H5zM8 10V7a4 4 0 0 1 8 0v3M12 14v3"/></svg>Privacy and Confidentiality'
  row.append(privacy)
  const hint = card.querySelector('p')
  hint.id = 'nickhelp'
  hint.innerHTML = '<strong>You don’t need to use your real name.</strong> No password needed.'
  row.after(hint)
  card.querySelector('#nickname').setAttribute('aria-describedby', 'nickhelp')
  form.querySelector('button[type="submit"]').textContent = 'Open the rights guide'
 }
 const choices = form.querySelector('.rights')
 const radios = [...choices.querySelectorAll('input[name="rights"]')]
 const alternative = form.querySelector('.alternative')
 const change = alternative.querySelector('.change')
 const disclosure = card.querySelector('details')
 const waiver = card.querySelector('[name="waiver"]')
 const submit = form.querySelector('button[type="submit"]')
 // Direct patient entry only. Choosing Yes reveals the terms but never accepts them.
 if (login.classList.contains('direct-entry')) {
  const label = waiver.closest('label')
  const error = document.createElement('p')
  error.className = 'validation'
  error.id = 'waiver-error'
  error.setAttribute('role', 'alert')
  function clearError() {
   error.remove()
   waiver.removeAttribute('aria-invalid')
   waiver.removeAttribute('aria-errormessage')
  }
  function resetWaiver() {
   clearError()
   disclosure.open = false
   waiver.checked = false
  }
  choices.addEventListener('change', () => {
   resetWaiver()
   disclosure.open = form.elements.rights.value === 'yes'
  })
  change.addEventListener('click', resetWaiver)
  form.addEventListener('reset', () => queueMicrotask(resetWaiver))
  waiver.addEventListener('change', clearError)
  waiver.addEventListener('invalid', event => {
   if (form.elements.rights.value !== 'yes' || form.querySelector(':invalid') !== waiver) return
   event.preventDefault()
   error.textContent = 'To open the guide, read and accept the waiver.'
   label.after(error)
   waiver.setAttribute('aria-invalid', 'true')
   waiver.setAttribute('aria-errormessage', error.id)
   waiver.focus()
  })
 }
 const declined = () => form.elements.rights.value === 'no'
 function sync() {
  const publicRole = form.elements.role.value === '3'
  card.hidden = !publicRole
  if (!publicRole) {
   disclosure.open = false
   waiver.checked = false
   submit.disabled = true
   return
  }
  const no = declined()
  if (no) {
   disclosure.open = false
   waiver.checked = false
  }
  alternative.hidden = !no
  disclosure.hidden = waiver.closest('label').hidden = submit.hidden = no
  waiver.disabled = submit.disabled = no
 }
 change.hidden = false
 for (const role of form.querySelectorAll('input[type=radio][name=role]')) role.addEventListener('change', sync)
 choices.addEventListener('change', sync)
 change.addEventListener('click', () => {
  for (const radio of radios) radio.checked = false
  sync()
  choices.focus()
 })
 form.addEventListener('reset', () => queueMicrotask(sync))
 form.addEventListener('submit', event => {
  if (form.elements.role.value !== '3' || declined()) event.preventDefault()
 })
 window.addEventListener('pageshow', sync)
 sync()
})();
