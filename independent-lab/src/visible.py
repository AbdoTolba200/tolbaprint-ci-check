import xml.etree.ElementTree as E, sys
root=E.parse(sys.argv[1]).getroot()
for node in root.iter("node"):
    a=node.attrib
    if a.get("text") or a.get("content-desc") or a.get("clickable")=="true":
        print(a.get("bounds",""),a.get("class","").split(".")[-1],a.get("text",""),a.get("content-desc",""),a.get("resource-id",""))
