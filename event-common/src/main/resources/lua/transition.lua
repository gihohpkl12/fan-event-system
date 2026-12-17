local state = redis.call('GET', KEYS[4])
local run = redis.call('INFO','server'):match('run_id:(%w+)')
if not run or state ~= 'OPEN:' .. run then return redis.error_reply('event not open on this primary') end
if ARGV[1] == 'SEALED' then
    local capacity = tonumber(redis.call('HGET', KEYS[5], 'capacity'))
    if not capacity or capacity < 1 or redis.call('GET', KEYS[1]) ~= '0' or redis.call('HLEN', KEYS[2]) ~= capacity
        or tonumber(redis.call('HGET', KEYS[5], 'published')) ~= capacity then return redis.error_reply('invalid sellout') end
elseif ARGV[1] ~= 'CLOSED' then return redis.error_reply('invalid state') end
redis.call('ZADD', KEYS[6], 0, ARGV[2])
redis.call('SET', KEYS[4], ARGV[1] .. ':' .. run)
return ARGV[1]
