import { parentPort, workerData } from 'node:worker_threads';
const { run }=await import(workerData.module);
parentPort.on('message',async ({id,payload})=>{
  const started=performance.now();
  try{const {value,outputBytes}=await run(payload);parentPort.postMessage({id,value,outputBytes,seconds:(performance.now()-started)/1000});}
  catch(error){parentPort.postMessage({id,error:error.stack??String(error)});}
});
