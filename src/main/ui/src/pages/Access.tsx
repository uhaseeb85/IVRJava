import {useEffect,useState,type FormEvent} from 'react'
import {ArrowRight,AudioLines,KeyRound,ShieldCheck,UserRoundPlus} from 'lucide-react'
import {brandList,call,type Member,type Session} from '../lib/staff'
import {label} from '../lib/policyReview'

export function SignIn({session,enter}:{session:Session;enter:(m:Member)=>void}) {
  const [register,setRegister]=useState(false)
  const [status,setStatus]=useState('')
  const [email,setEmail]=useState('')
  const [error,setError]=useState('')
  const [busy,setBusy]=useState(false)
  const [decision,setDecision]=useState('')
  const setup=session.setup
  const verify=status==='VERIFY'
  const rejected=status==='REJECTED'
  const title=setup?'Set up Studio':register?'Request access':verify?'Verify your email':rejected?'Update your request':'Sign in'
  async function submit(e:FormEvent<HTMLFormElement>) {
    e.preventDefault()
    setBusy(true);setError('')
    const data=new FormData(e.currentTarget)
    const fields=Object.fromEntries(data.entries())
    try {
      const resend=(e.nativeEvent as SubmitEvent).submitter?.getAttribute('value')==='resend'
      const body={...fields,brands:brandList(String(fields.brands||'')),code:resend?'resend':fields.code}
      if(register) {
        await call('staff/register',body)
        setRegister(false);setStatus(session.verification?'VERIFY':'PENDING')
      } else {
        const user=await call<Member>('staff/'+(setup?'setup':'login'),body)
        if(user.status==='ACTIVE') {enter(user); return}
        setDecision(user.decision);setStatus(user.status)
      }
    } catch(e){setError(e instanceof Error?e.message:'Request failed.')} finally{setBusy(false)}
  }
  return <main className="console welcome">
    <div className="studio access-shell">
      <div className="access-art">
        <div className="line"><AudioLines/> IVR Auth</div>
        <div><p>Policy Studio</p><h1>Design and review caller authentication.</h1>
          <p>Define the caller journey, test requirements and review changes together before they go live.</p></div>
        <div className="line"><ShieldCheck size={18}/> {session.environment} workspace</div>
      </div>
      <form className="stack access-form" onSubmit={submit}>
        <div>{register||setup?<UserRoundPlus/>:<KeyRound/>}<h1 className="mt-3">{title}</h1></div>
        {setup && <p className="sub">Create the first administrator on the server host. You can approve users and assign roles after setup.</p>}
        {register && <p className="sub">Business access requires approval. An administrator assigns staff roles.</p>}
        {verify && <p className="interpret">Enter the code sent to your email. Codes expire after 30 minutes.</p>}
        {status==='PENDING' && <p className="interpret">Access requested. Sign in again after a reviewer approves your account.</p>}
        {status==='DISABLED' && <p className="alert">This account is disabled. Contact your administrator.</p>}
        {rejected && <p className="alert">Request declined. {decision}</p>}
        {error && <p role="alert" className="alert">{error}</p>}
        <fieldset disabled={busy} className="stack">
          {(setup||register) && <label className="field">Full name<input name="name" required autoComplete="name"/></label>}
          <label className="field">Work email<input type="email" name="email" autoComplete="username" value={email} onChange={e=>setEmail(e.target.value)} required/></label>
          <label className="field">Password<input type="password" name="password" autoComplete={setup||register?'new-password':'current-password'} minLength={12} maxLength={256} required/>
            {(setup||register) && <small>Use at least 12 characters.</small>}</label>
          {setup && session.keyRequired && <label className="field">Setup key<input name="key" type="password" required/></label>}
          {register && <label className="field">Department<input name="department" required/></label>}
          {(register||rejected) && <>
            <label className="field">Requested brands<input name="brands" placeholder="Brand IDs, separated by commas"/></label>
            <label className="field">Reason for access<textarea name="reason" rows={2} required/></label>
          </>}
          {verify && <label className="field">Verification code<input name="code" required/></label>}
          <button className="primary">{busy?'Please wait…':setup?'Create administrator':register||rejected?'Submit request':verify?'Verify email':'Sign in'}<ArrowRight/></button>
          {verify && <button className="secondary" formNoValidate value="resend">Send another code</button>}
          {!setup && <button type="button" className="link" onClick={()=>{
            setRegister(!register && !status);setStatus('');setError('')
          }}>{register||status?'Back to sign in':'Request access'}</button>}
        </fieldset>
      </form>
    </div>
  </main>
}

export function Access({me}:{me:Member}) {
  const [users,setUsers]=useState<Member[]>([])
  const [error,setError]=useState('')
  const [search,setSearch]=useState('')
  const [busy,setBusy]=useState(false)
  const [message,setMessage]=useState('')
  const admin=me.role==='ADMIN'
  async function refresh() {
    try {setUsers(await call<Member[]>('staff/users'))} catch(e){setError(e instanceof Error?e.message:'Request failed.')}
  }
  useEffect(()=>{refresh()},[])
  async function manage(user:Member,e:FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const action=(e.nativeEvent as SubmitEvent).submitter?.getAttribute('value')
    const data=new FormData(e.currentTarget)
    setBusy(true);setError('');setMessage('')
    try {
      const role=String(data.get('role')||'BUSINESS')
      if(action==='approve' && !data.has('verified')) throw Error('Confirm identity and access before approval.')
      if((action==='approve'||action==='update') && role!=='BUSINESS' && !confirm('Grant '+role+' access across all brands to '+user.email+'?')) return
      await call('staff/users/'+action,{email:user.email,role,brands:brandList(String(data.get('brands')||'')),
        verified:data.has('verified'),delegate:data.has('delegate'),note:data.get('note')})
      setMessage('Updated '+user.email)
      await refresh()
    } catch(e){setError(e instanceof Error?e.message:'Request failed.')} finally {setBusy(false)}
  }
  const filtered=users.filter(u=>(u.email+' '+u.name+' '+u.status).toLowerCase().includes(search.toLowerCase()))
  return <section className="studio">
    <div><h1>{admin?'People & access':'Access requests'}</h1>
      <p className="sub">Business users can work on assigned brands and create new ones. Developers and administrators have access across brands.</p></div>
    <div className="line"><input aria-label="Search users" placeholder="Name, email or status" value={search} onChange={e=>setSearch(e.target.value)}/>
      <span className="pill changed">{users.filter(u=>u.status==='PENDING').length} awaiting approval</span>
      <button className="secondary push" onClick={refresh}>Refresh</button></div>
    {error && <p className="alert" role="alert">{error}</p>}{message && <p role="status" className="ok">{message}</p>}
    {!filtered.length && <p className="box pad">No matching accounts.</p>}
    {filtered.map(u=><details className="box pad" key={u.email+u.status+u.role+u.brands.join()+u.delegate} open={u.status==='PENDING'}>
      <summary>{u.name} · {u.email} · {label(u.role)} · {label(u.status)}</summary>
      <p className="sub mt-3">{u.department} · {u.reason||'No access note'} · {u.brands.join(', ')||'No brand list'}</p>
      {u.decision && <p>{u.decision}</p>}
      {u.email!==me.email && ['PENDING','ACTIVE','DISABLED'].includes(u.status) &&
        <form onSubmit={e=>manage(u,e)} className="mt-3"><fieldset disabled={busy} className="stack">
        <div className="fields">
          {admin && <label className="field">Role<select name="role" defaultValue={u.role}>
            <option value="BUSINESS">Business</option><option value="DEVELOPER">Developer</option><option value="ADMIN">Administrator</option></select></label>}
          <label className="field">Business brand IDs<input name="brands" defaultValue={u.brands.join(', ')}/></label>
          <label className="field">Decision note<input name="note" placeholder="Required for rejection"/></label>
        </div>
        {admin && <label><input type="checkbox" name="delegate" defaultChecked={u.delegate}/> Allow this developer to approve business registrations</label>}
        {u.status==='PENDING' ? <>
          <label><input type="checkbox" name="verified"/> I verified the applicant’s identity, email and brand access.</label>
          <div className="line"><button className="primary" value="approve">Approve access</button><button className="secondary" value="reject">Reject</button></div>
        </>:u.status==='DISABLED'?<button className="secondary" value="enable">Re-enable access</button>:
        <div className="line"><button className="primary" value="update">Save permissions</button><button className="secondary" value="disable">Disable account</button></div>}
      </fieldset></form>}
    </details>)}
  </section>
}
