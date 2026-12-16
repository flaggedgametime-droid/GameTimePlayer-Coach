function seedPoolFinals(categoryId) {
  const games = data.games.filter(game => game.categoryId === categoryId);
  const pool = games.filter(game => !game.poolFinish);
  if (!pool.length || pool.some(game => !resultState().reports[game.id])) return;
  const ranked = standings(categoryId, {games:pool, teams:new Set(pool.flatMap(game=>[game.homeTeamId,game.awayTeamId]))});
  for (const game of games.filter(game => game.poolFinish && !game.homeTeamId)) {
    const offset = game.poolFinish === 'final' ? 0 : 2;
    const pair = ranked.slice(offset,offset+2);
    if(pair.length!==2)continue;
    for(const [index,side] of ['home','away'].entries()){
      game[side+'TeamId']=pair[index].id;
      game[side+'TeamName']=pair[index].name;
    }
  }
}

const statNames=['points','touchdowns','passingTd','sacks','interceptions','interceptionsThrown','penalties','timeouts','conversions','conversionPoints','safeties','firstDowns','blitzes','playCalls'];
const statLabels=['Points','TD','Pass TD','Sacks','INT','INT thrown','Penalties','Timeouts','Conversions','Conversion points','Safeties','First downs','Blitzes','Play calls'];
const blankStats=()=>Object.fromEntries(statNames.map(name=>[name,0]));

function collectReportStats(saved,game) {
  let report;
  try {report=JSON.parse(saved.text);} catch {}
  const log=Array.isArray(report?.log)?report.log.filter(event=>event&&typeof event==='object'):[];
  const sides=[blankStats(),blankStats()];
  const players=new Map();
  const reversed=new Set(log.filter(event=>event.type==='SCORE_CORRECTION'&&event.correctsEventId).map(event=>event.correctsEventId));
  const find=(side,id,metadata={})=>{
    if(typeof id!=='string'||!id)return null;
    const teamId=game[side?'awayTeamId':'homeTeamId'];
    const scheduleRoster=data.teams.find(team=>team.id===teamId)?.roster||[];
    const reportRoster=report?.[side?'awayRoster':'homeRoster'];
    const member=(Array.isArray(reportRoster)?reportRoster:[]).find(player=>player?.id===id)||scheduleRoster.find(player=>player.id===id);
    const teamName=game[side?'awayTeamName':'homeTeamName'];
    const key=(teamId||teamName)+'\u0000'+id;
    if(!players.has(key))players.set(key,{...blankStats(),name:member?.name||metadata.playerName||metadata.quarterbackName||id,
      number:member?.number??member?.jerseyNumber??metadata.playerNumber??'',teamId,teamName,playerId:id});
    return players.get(key);
  };
  for(const event of log){
    if(event.reversed||reversed.has(event.id)||!['A','B'].includes(event.team))continue;
    const side=event.team==='A'?0:1;
    const own=sides[side];
    const m=event.metadata||{};
    const player=find(side,m.playerId,m);
    const add=(target,key,n=1)=>{if(target)target[key]+=n;};
    if(event.type==='SCORE'){
      const points=Number(event.pointsDelta);
      if(Number.isSafeInteger(points)&&points>=0)add(player,'points',points);
      if(m.scoringRuleId==='touchdown'){
        add(own,'touchdowns');add(player,'touchdowns');
        const passer=find(side,m.passerId||m.quarterbackId,{playerName:m.passerName||m.quarterbackName,playerNumber:m.passerNumber||m.quarterbackNumber});
        if(passer){add(own,'passingTd');add(passer,'passingTd');}
      }
    }
    if(event.type==='SCORE'&&String(m.scoringRuleId||'').startsWith('conversion_')){
      add(own,'conversions');add(player,'conversions');
      const points=Number(event.pointsDelta);
      if(Number.isSafeInteger(points)&&points>0){add(own,'conversionPoints',points);add(player,'conversionPoints',points);}
    }
    if(event.type==='SCORE'&&m.scoringRuleId==='safety'){add(own,'safeties');add(player,'safeties');}
    if(event.type==='FIRST_DOWN'){add(own,'firstDowns');add(player,'firstDowns');}
    if(event.type==='BLITZ_USED'){add(own,'blitzes');add(player,'blitzes');}
    if(event.type==='PLAY_CALL'){add(own,'playCalls');add(player,'playCalls');}
    if(event.type==='SACK'){add(own,'sacks');add(player,'sacks');}
    if(event.type==='INTERCEPTION'){
      add(own,'interceptions');add(player,'interceptions');add(sides[1-side],'interceptionsThrown');
      add(find(1-side,m.quarterbackId,{playerName:m.quarterbackName,playerNumber:m.quarterbackNumber}),'interceptionsThrown');
    }
    if(event.type==='PENALTY'){add(own,'penalties');add(player,'penalties');}
    if(event.type==='TIMEOUT_ACCEPTED'){add(own,'timeouts');add(player,'timeouts');}
  }
  sides[0].points=saved.home;sides[1].points=saved.away;
  return {sides,players:[...players.values()],log};
}


function tournamentPlayerStats(games) {
  const totals=new Map();
  const reports=resultState().reports||{};
  for(const game of games){
    const report=reports[game.id];
    if(!report)continue;
    for(const player of collectReportStats(report,game).players){
      const key=(player.teamId||player.teamName)+'\u0000'+player.playerId;
      if(!totals.has(key))totals.set(key,{...player,...blankStats()});
      const total=totals.get(key);
      for(const name of statNames)total[name]+=player[name];
    }
  }
  return [...totals.values()].sort((a,b)=>
    b.points-a.points||b.touchdowns-a.touchdowns||a.teamName.localeCompare(b.teamName)||a.name.localeCompare(b.name));
}
