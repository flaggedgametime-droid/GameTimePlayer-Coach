// Format-aware bracket graph. Match inputs refer to a seed, winner or loser.
const formatLabels={single:'Single Elimination',double:'Double Elimination',roundRobin:'Round Robin'};
const seedRef=id=>({team:id||null}),winRef=id=>({match:id,outcome:'winner'}),loseRef=id=>({match:id,outcome:'loser'});
function seededOrder(size){let a=[1,2];while(a.length<size){const sum=a.length*2+1;a=a.flatMap(n=>[n,sum-n])}return a}
function buildFormatGraph(format,seeds){let nodes=[],lanes=[];const addRound=(label,lane,pairs)=>{const round={label,lane,ids:[]};for(const pair of pairs){const m={key:'m'+nodes.length,inputs:pair,gameId:null,label:label+' · Match '+(round.ids.length+1),lane,stage:lanes.length};nodes.push(m);round.ids.push(m.key)}lanes.push(round);return round.ids};
if(format==='roundRobin'){let rotation=seeds.slice();if(rotation.length%2)rotation.push(null);for(let r=0;r<rotation.length-1;r++){const pairs=[];for(let i=0;i<rotation.length/2;i++){const a=rotation[i],b=rotation[rotation.length-1-i];if(a&&b)pairs.push([seedRef(a),seedRef(b)])}addRound('Round '+(r+1),'roundRobin',pairs);rotation=[rotation[0],rotation.at(-1),...rotation.slice(1,-1)]}return{nodes,lanes}}
let size=2;while(size<seeds.length)size*=2;const order=seededOrder(size),winners=[];let prev=[];for(let r=0,count=size/2;count>=1;r++,count/=2){const pairs=Array.from({length:count},(_,i)=>r===0?[seedRef(seeds[order[2*i]-1]),seedRef(seeds[order[2*i+1]-1])]:[winRef(prev[2*i]),winRef(prev[2*i+1])]);prev=addRound(count===1?'Final':count===2?'Semifinals':'Round '+(r+1),'winners',pairs);winners.push(prev)}if(format==='single')return{nodes,lanes,championRef:winRef(prev[0])};
let lb;if(size===2)lb=loseRef(winners[0][0]);else{let l=addRound('Losers round 1','losers',Array.from({length:winners[0].length/2},(_,i)=>[loseRef(winners[0][2*i]),loseRef(winners[0][2*i+1])]));let n=2;for(let r=1;r<winners.length;r++){// Cross the incoming winners-bracket losers to reduce immediate rematches.
const incoming=winners[r].slice().reverse();l=addRound('Losers round '+n++,'losers',l.map((id,i)=>[winRef(id),loseRef(incoming[i])]));if(r<winners.length-1)l=addRound('Losers round '+n++,'losers',Array.from({length:l.length/2},(_,i)=>[winRef(l[2*i]),winRef(l[2*i+1])]))}lb=winRef(l[0])}
const gf=addRound('Grand final','finals',[[winRef(winners.at(-1)[0]),lb]])[0];const reset=addRound('Grand final reset (if needed)','finals',[[winRef(gf),loseRef(gf)]])[0];nodes.find(n=>n.key===reset).resetOf=gf;return{nodes,lanes,grandFinal:gf,resetFinal:reset}}
function upgradeBracket(b){if(b.nodes)return;const graph=buildFormatGraph('single',b.seeds);const old=b.rounds?.flat()||[];graph.nodes.forEach((m,i)=>m.gameId=old[i]?.gameId||null);Object.assign(b,graph,{format:'single'});}
function resolveInput(b,ref){if('team'in ref)return{ready:true,team:ref.team};const m=b.nodes.find(n=>n.key===ref.match);return m?.resolved?{ready:true,team:m[ref.outcome]||null}:{ready:false,team:null}}
function removeNodeGame(m){if(m.gameId){data.games=data.games.filter(g=>g.id!==m.gameId);delete resultState().reports[m.gameId]}m.gameId=null}
function nextMatchTime(b,m,pair){let time=b.start;for(const ref of m.inputs){if(!ref.match)continue;const parent=b.nodes.find(n=>n.key===ref.match),g=data.games.find(g=>g.id===parent?.gameId);if(g)time=Math.max(time,g.scheduledTimeMillis+b.slot*60000)}const windowMs=b.slot*60000;for(let tick=0;tick<100000;tick++,time+=windowMs){for(const field of data.fields){if(!data.games.some(g=>Math.abs(g.scheduledTimeMillis-time)<windowMs&&(g.fieldId===field.id||pair.includes(g.homeTeamId)||pair.includes(g.awayTeamId))))return{time,field}}}throw Error('Could not find a free field and time for this game.')}
syncBrackets=function(category){if(scheduleLocked())return;for(const [cat,b] of Object.entries(resultState().brackets)){if(category!=null&&cat!==category)continue;upgradeBracket(b);if(b.reserved&&!b.seeded)continue;delete b.champion;for(const m of b.nodes){const inputs=m.inputs.map(ref=>resolveInput(b,ref)),ready=inputs.every(x=>x.ready),pair=inputs.map(x=>x.team);m.resolved=false;delete m.winner;delete m.loser;m.pair=inputs.map(x=>x.ready?x.team:undefined);m.inactive=false;
if(m.resetOf){const gf=b.nodes.find(n=>n.key===m.resetOf);if(!gf.resolved){if(!b.reserved)removeNodeGame(m);continue}if(gf.winner===gf.pair[0]){if(!b.reserved)removeNodeGame(m);m.inactive=true;m.resolved=true;m.winner=gf.winner;continue}}
let g=data.games.find(g=>g.id===m.gameId);if(b.reserved&&g){const score=resultState().reports[g.id];if(ready&&pair.every(Boolean)&&!score){const home=data.teams.find(t=>t.id===pair[0]),away=data.teams.find(t=>t.id===pair[1]);if(home&&away)Object.assign(g,{homeTeamId:home.id,awayTeamId:away.id,homeTeamName:home.name,awayTeamName:away.name,homePrimaryColor:home.primaryColor,awayPrimaryColor:away.primaryColor})}else if(!score&&(!ready||!pair.every(Boolean))){g.homeTeamId='';g.awayTeamId='';g.homeTeamName=g.reservedHomeLabel||g.homeTeamName;g.awayTeamName=g.reservedAwayLabel||g.awayTeamName}}else if(g&&(!ready||g.homeTeamId!==pair[0]||g.awayTeamId!==pair[1])){removeNodeGame(m);g=null}if(!ready)continue;if(!pair[0]||!pair[1]){removeNodeGame(m);m.resolved=true;m.winner=pair[0]||pair[1]||null;m.loser=null;continue}
if(!g){const a=data.teams.find(t=>t.id===pair[0]),z=data.teams.find(t=>t.id===pair[1]);if(!a||!z||!data.fields.length)continue;const free=nextMatchTime(b,m,pair);g=gameRecord(data,a,z,free.field,free.time);g.builderBracket=cat;g.builderFormat=b.format;data.games.push(g);m.gameId=g.id}else{g.builderFormat=b.format}
const score=resultState().reports[g.id];if(score&&(score.home!==score.away||b.format==='roundRobin')){m.resolved=true;m.winner=score.home===score.away?null:score.home>score.away?pair[0]:pair[1];m.loser=score.home===score.away?null:score.home>score.away?pair[1]:pair[0]}}
if(b.format==='single'){const x=resolveInput(b,b.championRef);if(x.ready)b.champion=x.team}else if(b.format==='double'){const reset=b.nodes.find(n=>n.key===b.resetFinal);if(reset.resolved)b.champion=reset.winner}else{b.complete=b.nodes.every(n=>n.resolved)}}};
function scheduledBracketGames(category) {
  const games = data.games.filter(game => game.categoryId === category);
  return games
    .sort((a,b) => a.scheduledTimeMillis - b.scheduledTimeMillis ||
      compareFields(data.fields.find(field => field.id === a.fieldId), data.fields.find(field => field.id === b.fieldId)));
}

// Legacy tournament exports store matchups without pool IDs. Each connected
// group of scheduled pool opponents represents one pool.
function scheduledPools(games) {
  const pools = [];
  for (const game of games) {
    const opponents = [game.homeTeamId, game.awayTeamId];
    const joined = pools.filter(pool => opponents.some(id => pool.teams.has(id)));
    const pool = joined[0] ?? {teams: new Set(), games: []};
    opponents.forEach(id => pool.teams.add(id));
    pool.games.push(game);
    for (const other of joined.slice(1)) {
      other.teams.forEach(id => pool.teams.add(id));
      pool.games.push(...other.games);
      pools.splice(pools.indexOf(other), 1);
    }
    if (!joined.length) pools.push(pool);
  }
  return pools;
}

function renderScheduledBracket(category, games) {
  const reports = resultState().reports;
  const teamOrder = new Map(data.teams.map((team, index) => [team.id, index]));
  const poolOrder = pool => Math.min(...Array.from(pool.teams, id => teamOrder.get(id) ?? Infinity));
  const poolGames = games.filter(game => !game.builderBracket || game.builderFormat === 'roundRobin');
  const playoffGames = games.filter(game => game.builderBracket && game.builderFormat !== 'roundRobin');
  const pools = scheduledPools(poolGames).sort((a, b) => poolOrder(a) - poolOrder(b));
  if (playoffGames.length) pools.push({games: playoffGames, playoff: true});
  const gameOrder = new Map(games.map((game, index) => [game.id, index]));
  return pools.map((pool, index) => {
    pool.games.sort((a, b) => gameOrder.get(a.id) - gameOrder.get(b.id));
    const completed = pool.games.filter(game => reports[game.id] || game.status === 'COMPLETED').length;
    const rows = pool.playoff ? [] : standings(category, pool);
    const label = pool.playoff ? 'Scheduled playoff games' : 'Pool ' + (index + 1);
    return `<section class="card bracket-lane">
      <h2>${label}</h2>
      <p>${completed} of ${pool.games.length} games completed</p>
      <div class="bracket-scroll"><div class="full-bracket format-board">${pool.games.map(game => {
        const report = reports[game.id];
        const final = report || game.status === 'COMPLETED';
        const field = data.fields.find(field => field.id === game.fieldId);
        return `<section class="bracket-round"><div class="match ${final ? 'finished' : ''}">
          <small>${esc(new Date(game.scheduledTimeMillis).toLocaleString())} · ${esc(field?.name)}</small>
          <div class="${report?.home > report?.away ? 'match-winner' : ''}"><span>${esc(game.homeTeamName)}</span><b>${report?.home ?? ''}</b></div>
          <div class="${report?.away > report?.home ? 'match-winner' : ''}"><span>${esc(game.awayTeamName)}</span><b>${report?.away ?? ''}</b></div>
          <small>${final ? 'Completed' : 'Scheduled'}</small>
          ${reportViewButton(game)}
        </div></section>`;
      }).join('')}</div></div>
      ${pool.playoff ? '' : `<div class="tablewrap"><table aria-label="${label} standings">
        <tr><th>Rank</th><th>Team</th><th>W</th><th>L</th><th>T</th><th>+/−</th></tr>
        ${rows.map((row, rank) => `<tr><td>${rank + 1}</td><td>${esc(row.name)}</td>
          <td>${row.wins}</td><td>${row.losses}</td><td>${row.ties}</td><td>${row.diff}</td></tr>`).join('')}
      </table></div>`}
    </section>`;
  }).join('');
}

let bracketZoom = 65;
function setBracketZoom(value) {
  bracketZoom = Number(value);
  $('#live-bracket').style.setProperty('--bracket-zoom', bracketZoom / 100);
}

function bracketSetup(){
  const cat=currentCategory();
  const entry = view === 'Full bracket viewer'
    ? `<form id="bracket-report" onsubmit="event.preventDefault();submitBracketReport(this)">
        <label>Paste Game Report<textarea name="report" rows="2" required></textarea></label>
        <div class="row"><button class="yellow" type="submit">Post report</button><span id="bracket-report-status" role="status"></span></div>
      </form>`
    : `<button type="button" onclick="go('Full bracket viewer')">Open Full Bracket Viewer</button>`;
  const controls = `<div class="card bracket-controls">
    <div><label>Bracket zoom<input type="range" min="25" max="100" value="${bracketZoom}" oninput="setBracketZoom(this.value)"></label>
      ${cat ? categoryChooser() : ''}</div>
    ${entry}
  </div>`;
  if (!cat) {
    $('#body').innerHTML = controls + '<div class="empty">Add divisions, categories and teams first.</div>';
    return;
  }
  const games = scheduledBracketGames(cat);
  const completed = games.filter(game => game.status === 'COMPLETED' || resultState().reports[game.id]).length;
  const progress = games.length
    ? `<div class="bracket-progress"><strong>${completed} of ${games.length} games complete</strong>
        <progress value="${completed}" max="${games.length}" aria-label="Division games completed"></progress></div>`
    : '';
  const content = games.length ? renderScheduledBracket(cat, games) :
    '<div class="empty">No games for this division and category on the Field Schedule.</div>';
  const buildButtons = view === 'Bracket builder' && !scheduleLocked() && !resultState().brackets[cat]?.reserved
    ? '<div class="row bracket-actions">' + Object.entries(formatLabels).map(([format, label]) =>
      `<button onclick="createPlayoff('${format}')">Build ${label}</button>`).join('') + '</div>'
    : '';
  $('#body').innerHTML = controls + buildButtons + progress +
    `<div id="live-bracket" style="--bracket-zoom:${bracketZoom / 100}">${content}</div>`;
}
brackets=bracketSetup;
fullBracket=bracketSetup;
createPlayoff=function(format){const cat=currentCategory();if(resultState().brackets[cat]?.reserved)return toast('Use Seed Playoffs for this reserved bracket.');if(scheduleLocked())return toast('Imported schedule is locked.');const rows=standings(cat);if(rows.length<2)return toast('At least two teams are needed.');if(!data.fields.length)return toast('Add at least one field first.');modal('Set up '+formatLabels[format],input('First kickoff','start',localDate(Date.now()),'datetime-local','required')+input('Game window (minutes)','slot',35,'number','min="1" max="180" required')+`<label class="full">Teams in seed order — one full team name per line<textarea name="seeds" style="min-height:180px">${esc(rows.map(r=>r.name).join('\n'))}</textarea></label><p class="full">${resultState().brackets[cat]?'Saving replaces this category’s existing bracket and its reports. ':''}The full ${format==='roundRobin'?'round-robin schedule':'bracket'} appears directly below setup. Every matchup becomes playable automatically when its teams are known.</p>`,f=>{const names=f.seeds.split('\n').map(n=>n.trim()).filter(Boolean),ts=names.map(n=>rows.find(r=>r.name===n));if(ts.length!==rows.length||ts.some(t=>!t)||new Set(ts.map(t=>t.id)).size!==rows.length)throw Error('List each team exactly once using its full name.');if(new Set(rows.map(r=>r.name)).size!==rows.length)throw Error('Give teams unique names before seeding.');const start=new Date(f.start).getTime(),slot=+f.slot;if(!Number.isFinite(start)||!Number.isInteger(slot)||slot<1||slot>180)throw Error('Check the start time and game window.');const old=data.games.filter(g=>g.builderBracket===cat);data.games=data.games.filter(g=>g.builderBracket!==cat);old.forEach(g=>delete resultState().reports[g.id]);const seeds=ts.map(t=>t.id);resultState().brackets[cat]={format,seeds,start,slot,...buildFormatGraph(format,seeds)};syncBrackets()})};
function refLabel(b,ref){if('team'in ref)return ref.team?data.teams.find(t=>t.id===ref.team)?.name||'Missing team':'BYE';return (ref.outcome==='winner'?'Winner':'Loser')+' of '+(b.nodes.find(n=>n.key===ref.match)?.label||'earlier game')}
function formatMatchCard(b,m){if(m.inactive)return '<div class="match muted">Reset not needed — undefeated finalist won.</div>';const r=resultState().reports[m.gameId],g=data.games.find(g=>g.id===m.gameId);return `<div class="match ${r?'finished':''}"><small>${esc(m.label)}</small>${m.inputs.map((ref,i)=>`<div class="${r&&m.winner===m.pair[i]?'match-winner':''}"><span>${esc(m.pair[i]===undefined?refLabel(b,ref):m.pair[i]===null?'BYE':data.teams.find(t=>t.id===m.pair[i])?.name||'Missing team')}</span><b>${r?(i?r.away:r.home):''}</b></div>`).join('')}${g?`<small>${new Date(g.scheduledTimeMillis).toLocaleString()} · ${esc(data.fields.find(f=>f.id===g.fieldId)?.name)}</small>${reportViewButton(g)}`:m.resolved?'<small>Bye — automatically advanced</small>':'<small>Automatically fills when earlier games finish</small>'}</div>`}
function formatRound(b,round,ids=round.ids){return `<section class="bracket-round"><h3>${esc(round.label)}</h3><div class="round-games">${ids.map(id=>formatMatchCard(b,b.nodes.find(n=>n.key===id))).join('')}</div></section>`}
function renderFormatBracket(b){const head=`<div class="card"><div class="cardhead"><h2>${formatLabels[b.format]}</h2><button onclick="window.print()">Print</button></div>${b.champion?`<h2 class="good">🏆 ${esc(data.teams.find(t=>t.id===b.champion)?.name)} — Champion</h2>`:b.format==='roundRobin'?`<p>${b.complete?'All games complete. Review final standings for remaining ties.':'Results automatically update standings as each game finishes.'}</p>`:'<p>Posted game results automatically populate the next matchup.</p>'}</div>`;
if(b.format==='single'){const wr=b.lanes,final=wr.at(-1);return head+`<div class="bracket-scroll"><div class="full-bracket format-board">${wr.slice(0,-1).map(r=>formatRound(b,r,r.ids.slice(0,r.ids.length/2))).join('')}<section class="final-column"><h2>CHAMPIONSHIP</h2>${formatMatchCard(b,b.nodes.find(n=>n.key===final.ids[0]))}</section>${wr.slice(0,-1).reverse().map(r=>formatRound(b,r,r.ids.slice(r.ids.length/2))).join('')}</div></div>`}
if(b.format==='double')return head+['winners','losers','finals'].map(lane=>`<div class="card bracket-lane"><h2>${lane==='winners'?'Winners bracket':lane==='losers'?'Losers bracket':'Championship & reset'}</h2><div class="bracket-scroll"><div class="full-bracket format-board">${b.lanes.filter(r=>r.lane===lane).map(r=>formatRound(b,r)).join('')}</div></div></div>`).join('');
return head+`<div class="bracket-scroll"><div class="full-bracket format-board">${b.lanes.map(r=>formatRound(b,r)).join('')}</div></div><div class="card"><h2>Round Robin standings</h2><div class="tablewrap"><table><tr><th>TEAM</th><th>W</th><th>L</th><th>T</th><th>FOR</th><th>AGAINST</th><th>+/−</th></tr>${standings(currentCategory()).map(r=>`<tr><td>${esc(r.name)}</td>${['wins','losses','ties','for','against','diff'].map(k=>`<td>${r[k]}</td>`).join('')}</tr>`).join('')}</table></div></div>`}
render();
