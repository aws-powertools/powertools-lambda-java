FROM squidfunk/mkdocs-material@sha256:997ad15d443d1b1326f401a91d373d65bef2b197d3c8c677d4498125db69841f

COPY requirements.txt /tmp/
RUN pip install --require-hashes -r /tmp/requirements.txt
