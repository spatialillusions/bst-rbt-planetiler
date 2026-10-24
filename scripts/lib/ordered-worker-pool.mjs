import { Worker } from 'node:worker_threads';

/** Bounded CPU workers with submission-order, caller-thread commits. */
export class OrderedWorkerPool {
  constructor(module,{threads=8,maximumInputBytes=64*1024*1024,maximumResultBytes=257*1024*1024,taskSeconds=300}={}) {
    if(!Number.isInteger(threads)||threads<1||threads>32||![maximumInputBytes,maximumResultBytes].every(n=>Number.isSafeInteger(n)&&n>0)||!Number.isInteger(taskSeconds)||taskSeconds<1||taskSeconds>3600)throw new Error('Invalid worker pool budget');
    Object.assign(this,{threads,maximumInputBytes,maximumResultBytes,taskSeconds});this.pending=[];this.waiting=[];this.slots=[];
    this.weight=0;this.peakWeight=0;this.peakPending=0;this.active=0;this.peakActive=0;this.submitted=0;this.completed=0;this.workerSeconds=0;this.maximumTaskSeconds=0;this.maximumActualResultBytes=0;
    for(let i=0;i<threads;i++) {
      const worker=new Worker(new URL('./ordered-worker-bridge.mjs',import.meta.url),{workerData:{module:String(module)},resourceLimits:{maxOldGenerationSizeMb:256}}),slot={worker,item:null};this.slots.push(slot);
      worker.on('error',error=>this.fail(error));worker.on('exit',code=>{if(!this.closed)this.fail(new Error('CPU worker exited unexpectedly: '+code));});
      worker.on('message',message=>{
        const item=slot.item;if(!item||message.id!==item.id){this.fail(new Error('Unexpected CPU worker response'));return;}
        clearTimeout(item.timer);slot.item=null;this.active--;
        if(message.error){this.fail(new Error(message.error));return;}
        if(!Number.isSafeInteger(message.outputBytes)||message.outputBytes<0||message.outputBytes>this.maximumResultBytes){this.fail(new Error('Worker result exceeds output budget'));return;}
        this.workerSeconds+=message.seconds;this.maximumTaskSeconds=Math.max(this.maximumTaskSeconds,message.seconds);this.maximumActualResultBytes=Math.max(this.maximumActualResultBytes,message.outputBytes);
        item.resolve({value:message.value});this.dispatch();
      });
    }
  }
  fail(error) {if(this.failed||this.closed)return;this.failed=error;for(const item of this.pending){clearTimeout(item.timer);item.resolve({error});}}
  dispatch() {
    if(this.failed||this.closed)return;
    for(const slot of this.slots)if(!slot.item&&this.waiting.length){
      const item=this.waiting.shift();slot.item=item;this.active++;this.peakActive=Math.max(this.peakActive,this.active);
      item.timer=setTimeout(()=>this.fail(new Error('CPU task deadline exceeded: '+item.id)),this.taskSeconds*1000);
      try{slot.worker.postMessage({id:item.id,payload:item.payload});item.payload=undefined;}catch(error){this.fail(error);}
    }
  }
  async submit(payload,inputBytes,commit) {
    if(this.failed)throw this.failed;if(this.closed)throw new Error('Worker pool closed');
    if(!Number.isSafeInteger(inputBytes)||inputBytes<1||inputBytes>this.maximumInputBytes)throw new Error('Input exceeds worker queue budget');
    while(this.pending.length&&(this.pending.length>=2*this.threads||this.weight+inputBytes>this.maximumInputBytes))await this.commitFirst();
    if(this.failed)throw this.failed;
    const item={id:++this.submitted,payload,weight:inputBytes,commit};item.promise=new Promise(resolve=>item.resolve=resolve);
    this.pending.push(item);this.waiting.push(item);this.weight+=inputBytes;this.peakWeight=Math.max(this.peakWeight,this.weight);this.peakPending=Math.max(this.peakPending,this.pending.length);this.dispatch();
  }
  async commitFirst() {
    const item=this.pending[0],outcome=await item.promise;
    if(outcome.error)throw outcome.error;
    try{await item.commit(outcome.value);}catch(error){this.fail(error);throw error;}
    this.pending.shift();this.weight-=item.weight;this.completed++;
  }
  async drain(){while(this.pending.length)await this.commitFirst();if(this.failed)throw this.failed;}
  diagnostics(){return {threads:this.threads,submitted:this.submitted,completed:this.completed,peakActiveWorkers:this.peakActive,maximumPendingItems:2*this.threads,peakPendingItems:this.peakPending,maximumQueuedInputBytes:this.maximumInputBytes,peakQueuedInputBytes:this.peakWeight,maximumResultBytesPerItem:this.maximumResultBytes,maximumBufferedResultBytes:2*this.threads*this.maximumResultBytes,maximumActualResultBytes:this.maximumActualResultBytes,workerSeconds:this.workerSeconds,maximumTaskSeconds:this.maximumTaskSeconds};}
  async close(){this.closed=true;for(const item of this.pending)clearTimeout(item.timer);await Promise.all(this.slots.map(slot=>slot.worker.terminate()));}
}
