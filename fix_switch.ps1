$str1 = "            switch (status) {`r`n                case ATTACK:`r`n                    attack();`r`n                    break;`r`n                case COMBAT:"
$repl1 = "            switch (status) {`r`n                case ATTACK:`r`n                    attack();`r`n                    break;`r`n                case IDLE:`r`n                    UtilMicro.stop(unit);`r`n                    break;`r`n                case COMBAT:"

$content = Get-Content -Raw src/ecgberht/Agents/VultureAgent.java
$content = $content.Replace($str1, $repl1)
$content | Set-Content -NoNewline src/ecgberht/Agents/VultureAgent.java
