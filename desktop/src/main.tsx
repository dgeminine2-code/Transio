import React from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';
declare global {interface Window {transio?: {health:()=>Promise<{status:string}>}}}
function App(){const [status,setStatus]=React.useState('Chưa kiểm tra');async function check(){try{if(!window.transio)throw Error();setStatus((await window.transio.health()).status)}catch{setStatus('Không kết nối được backend')}}return <main><small>TRANSIO / FOUNDATION</small><h1>Live Meeting Box</h1><p>Overlay prototype — chưa thu âm hoặc dịch thật.</p><button onClick={check}>Kiểm tra backend</button><p>{status}</p></main>}
createRoot(document.getElementById('root')!).render(<App/>);
