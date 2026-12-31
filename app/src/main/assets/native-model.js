// The Builder modules own report validation, ranking and bracket advancement.
function snapshot() {
  const state = resultState();
  const ranks = Object.fromEntries(data.categories.map(category => {
    const games = data.games.filter(game => game.categoryId === category.id &&
      !game.poolFinish && !game.reservation && (!game.builderBracket || game.builderFormat === 'roundRobin'));
    const pools = scheduledPools(games.filter(game => game.homeTeamId && game.awayTeamId));
    const groups = pools.length > 1 ? pools.map(pool => standings(category.id, pool)) :
      [standings(category.id, {games, teams:new Set(data.teams.filter(team => team.categoryId === category.id).map(team => team.id))})];
    return [category.id, groups];
  }));
  return {data,ranks};
}

function loadTournament(raw) {
  const next = JSON.parse(raw.replace(/^\uFEFF/, ''));
  if (!next.tournament?.id || !['games','teams','fields','divisions','categories'].every(key => Array.isArray(next[key]))) {
    throw Error('Choose a Game Time tournament export.');
  }
  data = next;
  const state = resultState();
  state.reports ??= {};
  state.brackets ??= {};
  state.order ??= ['wins','h2h','diff','for'];
  return snapshot();
}

function ingestReports(files) {
  let applied = 0;
  let rejected = 0;
  const waiting = [];
  for (const file of files) {
    try {
      const report = JSON.parse(file.trim().replace(/^\uFEFF/,''));
      if (!['COMPLETED','HALFTIME'].includes(report.status) || !Number.isSafeInteger(report.scheduledTimeMillis) ||
          ![report.fieldName,report.homeTeamName,report.awayTeamName].every(value => typeof value === 'string' && value.trim()) ||
          ![report.homeScore,report.awayScore].every(score => Number.isSafeInteger(score) && score >= 0)) throw Error('Invalid report');
      const {code} = reportIdentity(JSON.stringify(report));
      if (!code) delete report.fieldId;
      const scheduled = code && data.games.find(game => [game.id, game.gameCode, game.code].includes(code));
      if (scheduled?.reservation && (!scheduled.homeTeamId || !scheduled.awayTeamId)) {
        waiting.push(file);
        continue;
      }
      const before = JSON.stringify(data);
      try {
        const result = postScheduleReport(JSON.stringify(report));
        if (result.startsWith('Completed:')) {
          const updated = code ? data.games.find(game => [game.id, game.gameCode, game.code].includes(code)) :
            data.games.find(game => game.scheduledTimeMillis === report.scheduledTimeMillis &&
              data.fields.find(field => field.id === game.fieldId)?.name.trim() === report.fieldName.trim());
          if (updated) {
            seedPoolFinals(updated.categoryId);
            if (canSeedPlayoffs(updated.categoryId)) seedPlayoffs(updated.categoryId);
          }
        }
        if (/^(Completed|Halftime|Updated stats):/.test(result)) applied++;
      } catch (error) {
        data = JSON.parse(before);
        throw error;
      }
    } catch {
      rejected++;
    }
  }
  return {applied,rejected,waiting,...snapshot()};
}

function gameDetails(id) {
  const game = data.games.find(game => game.id === id);
  const report = resultState().reports[id];
  if (!game || !report) return {};
  const stats = collectReportStats(report, game);
  stats.log.sort((a,b) => Number(a.sequence) - Number(b.sequence));
  return { ...stats, statNames, statLabels };
}
function playerTotals(divisionId, categoryId) {
  return {players:tournamentPlayerStats(data.games.filter(game=>
    (!divisionId||game.divisionId===divisionId)&&(!categoryId||game.categoryId===categoryId))),statNames,statLabels};
}

function personalTotals(id) { return {players:tournamentPlayerStats(data.games).filter(p=>{const member=data.teams.find(t=>t.id===p.teamId)?.roster?.find(m=>m.id===p.playerId);return coreId(member||{id:p.playerId})===coreId({id});}),statNames,statLabels}; }

function coreId(p){
  return String(p.corePlayerId||p.permanentPlayerId||p.playerId||p.id||'').replace(/_\d+$/,'');
}
function rosterPreview(raw,existing,lock){
  const doc=JSON.parse(raw.replace(/^\uFEFF/,''));
  const teams=Array.isArray(doc.teams)?doc.teams.filter(t=>t.roster?.length):[doc];
  const seen=new Set(), result=[];
  let skipped=0;
  for(const t of teams){
    const id=String(t.teamId||t.id||'').trim(),name=t.teamName||t.name;
    if(lock&&id!==lock)continue;
    if(!id||typeof name!=='string'||!name.trim()||seen.has(id)||!Array.isArray(t.roster)||!t.roster.length)
      throw Error('Expected a team ID, name and nonempty Game Time roster.');
    seen.add(id);
    const roster=[...(existing.find(x=>x.id===id)?.roster||[])],added=[];
    for(const p of t.roster){
      if(!p||!['string','number'].includes(typeof p.id)||!String(p.id).trim()||String(p.id)!==String(p.id).trim()||!coreId(p)||typeof p.name!=='string'||!p.name.trim()||(p.teamId!=null&&String(p.teamId)!==id))
        throw Error('Invalid player ID, name or team in '+name);
      const old=roster.find(o=>String(o.id)===String(p.id)||coreId(o)===coreId(p));
      if(old){
        if(String(old.id)!==String(p.id)||old.name!==p.name||coreId(old)!==coreId(p))throw Error('Conflicting identity for '+p.name+' on '+name);
        skipped++;continue;
      }
      roster.push(p);added.push(p);
    }
    result.push({id,name,logoUrl:t.logoUrl||'',roster,added});
  }
  if(!result.length)throw Error(lock?'No roster for your assigned team.':'No team rosters found.');
  return {teams:result,skipped};
}
function reportIndex(){
  const rows=[],reports=resultState().reports||{};
  for(const g of data.games){
    const r=reports[g.id];if(!r)continue;
    let original;
    try{original=JSON.parse(r.text)}catch{continue}
    for(const p of collectReportStats(r,g).players){
      const member=data.teams.find(t=>t.id===p.teamId)?.roster?.find(m=>m.id===p.playerId);
      rows.push({...p,core:coreId(member||p),game:g.id,time:g.scheduledTimeMillis,
        fixture:g.homeTeamName+' vs '+g.awayTeamName,event:data.tournament.name,eventId:data.tournament.id,
        season:data.tournament.seasonName||data.tournament.season||data.tournament.seasonId||'',
        verified:r.verified===false||original?.verified===false?false:r.verified===true||original?.verified===true?true:r.confirmedAt?"confirmed":null});
    }
  }
  return {rows};
}
function careerView(history,id,mode,aliases){
  const rows=history.flatMap(h=>h.rows).filter(p=>p.core===id||aliases.some(a=>a.team===p.teamId&&a.id===p.playerId))
    .sort((a,b)=>b.time-a.time);
  const groups=new Map();
  function add(section,key,title,p){
    const k=JSON.stringify([section,key,p.verified]);
    if(!groups.has(k))groups.set(k,{section,title,verified:p.verified,values:blankStats(),games:new Set()});
    const group=groups.get(k);
    group.games.add(JSON.stringify([p.eventId,p.game]));
    for(const n of statNames)group.values[n]+=p[n];
  }
  for(const [i,p] of rows.entries()){
    const d=new Date(p.time),year=p.time?String(d.getFullYear()):'Undated';
    const month=p.time?year+'-'+String(d.getMonth()+1).padStart(2,'0'):year;
    const game=()=>add('Game history',[p.eventId,p.game,p.teamId],(p.time?d.toLocaleDateString()+' · ':'')+p.fixture+' · '+p.teamName,p);
    const team=()=>add('Team history',p.teamId,p.teamName,p);
    const event=()=>add('Tournaments',p.eventId,p.event,p);
    if(mode==='Profile'){
      add('Career','','All recorded games',p);
      if(p.season&&p.season===rows[0].season)add('Current season',p.season,String(p.season),p);
      if(i<3)game();team();event();
    }else if(mode==='Game History')game();
    else if(mode==='My Teams')team();
    else if(mode==='Tournaments')event();
    else{
      const title=mode==='Month'?month:mode==='Year'?year:mode==='Season'?String(p.season||'Season unspecified'):'All recorded games';
      add(mode,title,title,p);
    }
  }
  const sections=[...new Set([...groups.values()].map(g=>g.section))];
  return {groups:[...groups.values()].sort((a,b)=>sections.indexOf(a.section)-sections.indexOf(b.section)).map(g=>({
    section:g.section,title:g.title,source:g.verified===true?'Verified · Game Time':g.verified==='confirmed'?'Confirmed Game Time report':g.verified===false?'Unverified · Game Time':'Game Time report · verification unspecified',
    summary:[g.games.size+' GP',...statNames.map((n,i)=>g.values[n]?g.values[n]+' '+statLabels[i]:'').filter(Boolean)].join('   ')
  }))};
}

