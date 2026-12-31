// Private release candidate only. No credentials or session tokens in browser storage.
export function mountPrivateForm(root, role, onSignedIn) {
  const roles = ['Friend or Family Member','Medical Treatment Provider','Retained Legal Counsel']
  if (role !== 'admin' && !roles.includes(role)) throw Error('Unknown role')
  const form = document.createElement('form')
  const message = document.createElement('p')
  message.setAttribute('role','alert')
  const abort = new AbortController()
  root.replaceChildren(form,message)
  let path, waiting=false
  function field(label,name,type,autocomplete) {
    const el=document.createElement('input'),caption=document.createElement('label')
    caption.textContent=label
    el.name=name
    el.type=type
    el.autocomplete=autocomplete
    el.required=true
    caption.append(el)
    form.append(caption)
    return el
  }
  function display(step,setupKey) {
    form.replaceChildren()
    const button=document.createElement('button')
    button.type='submit'
    button.className='wide primary'
    path='/challenge'
    if(!step) {
      path=role==='admin'?'/admin':'/sign-in'
      field('Username','username','text','username').maxLength=32
      field('Password','password','password','current-password').maxLength=256
      button.textContent='Sign in'
    } else if(step==='NEW_PASSWORD_REQUIRED') {
      const password=field('New password (15 or more characters, with uppercase, lowercase, a number and a symbol)','value','password','new-password')
      password.minLength=15
      password.maxLength=256
      button.textContent='Set new password'
    } else if(step==='MFA_SETUP'||step==='SOFTWARE_TOKEN_MFA') {
      if(step==='MFA_SETUP'){
        if(!setupKey)throw Error('Missing setup key')
        const label=document.createElement('p'),code=document.createElement('code')
        label.textContent='Add this private key to your authenticator app. Never share it.'
        code.textContent=setupKey
        form.append(label,code)
      }
      const input=field('Six-digit authenticator code','value','text','one-time-code')
      input.inputMode='numeric'
      input.pattern='[0-9]{6}'
      input.maxLength=6
      button.textContent='Verify'
    } else throw Error('Unknown challenge')
    form.append(button)
    if(step)form.querySelector('input').focus()
  }
  form.addEventListener('submit',async event=>{
    event.preventDefault()
    if(waiting)return
    waiting=true
    message.textContent=''
    const body=new URLSearchParams(new FormData(form))
    if(path==='/sign-in')body.set('role',role)
    form.reset()
    form.querySelector('button').disabled=true
    try {
      const r=await fetch(path,{method:'POST',body,credentials:'same-origin',cache:'no-store',
        signal:abort.signal,redirect:'error'})
      if(!r.ok)throw Error('Denied')
      const data=await r.json()
      if(abort.signal.aborted)return
      if(data.signedIn===true) {
        root.replaceChildren()
        await onSignedIn()
      } else if(data.challenge)display(data.challenge,data.setupKey)
      else throw Error('Invalid response')
    } catch {
      if(!abort.signal.aborted) {
        display()
        message.textContent='Unable to sign in. Please start again.'
      }
    } finally {waiting=false}
  })
  display()
  return ()=>{abort.abort();root.replaceChildren()}
}
