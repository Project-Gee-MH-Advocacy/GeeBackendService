(()=>{
        const count=document.getElementById('visitorCount')
        let reading=false
        async function sync(restore=false){
          if(!restore&&(reading||document.hidden||!navigator.onLine||!count))return
          if(!restore)reading=true
          try{
            const opt={credentials:'omit',mode:'same-origin',cache:'no-store',referrerPolicy:restore?'origin':'no-referrer'}
            if(restore)Object.assign(opt,{method:'POST',keepalive:true,body:new URLSearchParams({page:'PAGE'})})
            else if(AbortSignal.timeout)opt.signal=AbortSignal.timeout(8000)
            const r=await fetch(restore?'/statistics/restore':'/visitor-count',opt)
            const v=r.status===200?await r.text():''
            if(count&&/^[0-9]{1,3}(,[0-9]{3})*$/.test(v)&&(!count.textContent||Number(v.replaceAll(',',''))>Number(count.textContent.replaceAll(',','')))){count.textContent=v;count.parentNode.classList.add('visitor-total');count.parentNode.hidden=false}
          }catch{}finally{if(!restore)reading=false}
        }
        addEventListener('pageshow',e=>{if(e.persisted)sync(true)})
        document.addEventListener('visibilitychange',()=>sync())
        addEventListener('online',()=>sync())
        setInterval(()=>sync(),5000)
        })()
