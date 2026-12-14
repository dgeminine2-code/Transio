import React from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';
function App(){
 const [status,setStatus]=React.useState('Chưa kiểm tra');
 async function check(){try{const res=await fetch('/api/v1/health');if(!res.ok)throw Error();const data=await res.json();setStatus(data.status);}catch{setStatus('Không kết nối được backend');}}
 return <main><small>TRANSIO / STARTER</small><h1>Workspace</h1><p>Base project — chưa tích hợp AI.</p><button onClick={check}>Kiểm tra backend</button><p>{status}</p></main>;
}
createRoot(document.getElementById('root')!).render(<App/>);
