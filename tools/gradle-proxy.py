import socket,threading,os,urllib.parse,base64,select
u=urllib.parse.urlparse(os.environ['https_proxy'])
auth=base64.b64encode(f'{u.username}:{u.password}'.encode()).decode()
def pipe(a,b):
    try:
        while True:
            r,_,_=select.select([a,b],[],[],60)
            if not r: break
            for s in r:
                d=s.recv(65536)
                if not d: raise ConnectionError
                (b if s is a else a).sendall(d)
    except Exception: pass
    finally:
        for s in (a,b):
            try: s.close()
            except Exception: pass
def handle(c):
    try:
        data=b''
        while b'\r\n\r\n' not in data: data+=c.recv(4096)
        line=data.split(b'\r\n')[0].decode()
        up=socket.create_connection(('198.19.0.1',3128),timeout=15)
        if line.startswith('CONNECT'):
            target=line.split()[1]
            up.sendall(f'CONNECT {target} HTTP/1.1\r\nHost: {target}\r\nProxy-Authorization: Basic {auth}\r\n\r\n'.encode())
            resp=b''
            while b'\r\n\r\n' not in resp: resp+=up.recv(4096)
            c.sendall(b'HTTP/1.1 200 Connection Established\r\n\r\n')
        else:
            up.sendall(data)
        pipe(c,up)
    except Exception as e:
        print('err',e,flush=True)
        c.close()
ss=socket.socket(); ss.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
ss.bind(('127.0.0.1',18080)); ss.listen(50); print('listening',flush=True)
while True:
    c,_=ss.accept(); threading.Thread(target=handle,args=(c,),daemon=True).start()
