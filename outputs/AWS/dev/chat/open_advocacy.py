"""Fixed loopback origin lets the browser reopen an opt-in encrypted practice plan."""
import threading, webbrowser
from server import Preview, Model
if __name__=='__main__':
    with Preview(Model(),port=46932) as app:
        app.page=app.page.replace('<html lang="en-CA">','<html lang="en-CA" data-advocacy>',1)
        timer=threading.Timer(28800,app.shutdown)
        timer.daemon=True
        timer.start()
        webbrowser.open(app.origin+'/#'+app.ticket)
        app.serve_forever()
